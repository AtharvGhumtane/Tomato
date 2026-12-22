package com.tomato.auth.application;

import com.tomato.auth.application.AccountService.RoleRequest;
import com.tomato.auth.application.AccountService.Session;
import com.tomato.auth.application.GoogleClient.GoogleUser;
import com.tomato.auth.domain.Account;
import com.tomato.auth.persistence.AccountRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** Turns a finished Google login into a Tomato session. */
@Service
public class GoogleLoginService {

    public static final int VALID_MINUTES = 10;

    public enum Next { DONE, SIGN_UP, LINK }

    /** DONE carries the session. SIGN_UP needs a role, and LINK needs the password of the existing account. */
    public record Result(Next next, String email, String name, Session session) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccountService accountService;
    private final AccountRepository accounts;
    private final PasswordService passwords;
    private final JdbcTemplate jdbc;

    public GoogleLoginService(AccountService accountService, AccountRepository accounts,
                              PasswordService passwords, JdbcTemplate jdbc) {
        this.accountService = accountService;
        this.accounts = accounts;
        this.passwords = passwords;
        this.jdbc = jdbc;
    }

    public static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Remembers who Google says this is and returns the one-time code for the browser. */
    @Transactional
    public String remember(GoogleUser user) {
        jdbc.update("DELETE FROM google_login WHERE expires_at < clock_timestamp()");
        String code = randomToken();
        jdbc.update("""
                INSERT INTO google_login(code_hash, subject, email, name, expires_at)
                VALUES (?, ?, ?, ?, clock_timestamp() + make_interval(mins => ?))
                """, hash(code), user.subject(), AccountService.normalize(user.email()), user.name(), VALID_MINUTES);
        return code;
    }

    @Transactional
    public Result finish(String code, String password, String name, RoleRequest role) {
        GoogleUser user = find(code);
        Account known = accounts.findByGoogleSubject(user.subject()).orElse(null);
        if (known != null) {
            return done(code, user, accountService.openAccount(known));
        }
        Account sameEmail = accounts.findByEmail(user.email()).orElse(null);
        if (sameEmail != null) {
            return link(code, user, sameEmail, password);
        }
        if (role == null) {
            return new Result(Next.SIGN_UP, user.email(), user.name(), null);
        }
        String chosenName = name != null && !name.isBlank() ? name : user.name();
        return done(code, user, accountService.signUpWithGoogle(chosenName, user.email(), user.subject(), role));
    }

    /**
     * Emails are not verified at sign-up, so whoever made the existing account may not own this address.
     * Linking without the password would let them share the account of the real owner.
     */
    private Result link(String code, GoogleUser user, Account account, String password) {
        if (account.getGoogleSubject() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This email is linked to a different Google account");
        }
        if (password == null) {
            return new Result(Next.LINK, user.email(), account.getName(), null);
        }
        if (!passwords.matches(password, account.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "That password does not match this account");
        }
        account.setGoogleSubject(user.subject());
        return done(code, user, accountService.openAccount(account));
    }

    private Result done(String code, GoogleUser user, Session session) {
        if (jdbc.update("DELETE FROM google_login WHERE code_hash = ?", hash(code)) == 0) {
            throw expired(); // The same code was used at the same moment
        }
        return new Result(Next.DONE, user.email(), user.name(), session);
    }

    private GoogleUser find(String code) {
        List<GoogleUser> found = code == null ? List.of() : jdbc.query(
                "SELECT subject, email, name FROM google_login WHERE code_hash = ? AND expires_at > clock_timestamp()",
                (rs, n) -> new GoogleUser(rs.getString("subject"), rs.getString("email"), rs.getString("name")),
                hash(code));
        return found.stream().findFirst().orElseThrow(GoogleLoginService::expired);
    }

    private static ResponseStatusException expired() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This Google login has expired. Start again.");
    }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
