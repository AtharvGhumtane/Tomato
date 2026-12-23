package com.tomato.auth.application;

import com.tomato.auth.domain.Account;
import com.tomato.auth.domain.Identity;
import com.tomato.auth.domain.PartnerApplication;
import com.tomato.auth.domain.PartnerApplication.Vehicle;
import com.tomato.auth.domain.Role;
import com.tomato.auth.persistence.AccountRepository;
import com.tomato.auth.persistence.IdentityRepository;
import com.tomato.auth.persistence.PartnerApplicationRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Accounts of people who signed up, and the roles each of them uses. */
@Service
public class AccountService {

    private static final String EMAIL_TAKEN =
            "This email already has an account. Log in instead; you can add another role from your profile.";

    public record RestaurantDetails(
            @NotBlank @Size(max = 80) String name,
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng) {}

    /** A role to create: riders need a vehicle and restaurants need their details. */
    public record RoleRequest(@NotNull Role role, Vehicle vehicle, @Valid RestaurantDetails restaurant) {}

    public record Session(String token, long expires_in) {}

    public record RoleView(Role role, String status, String reason, Vehicle vehicle, RestaurantDetails restaurant) {}

    public record Profile(String id, Role role, String name, String email, boolean has_password,
                          boolean google_linked, String member_since, List<RoleView> roles) {}

    private final AccountRepository accounts;
    private final IdentityRepository identities;
    private final PartnerApplicationRepository applications;
    private final PasswordService passwords;
    private final TokenService tokens;

    public AccountService(AccountRepository accounts, IdentityRepository identities,
                          PartnerApplicationRepository applications, PasswordService passwords, TokenService tokens) {
        this.accounts = accounts;
        this.identities = identities;
        this.applications = applications;
        this.passwords = passwords;
        this.tokens = tokens;
    }

    @Transactional
    public Session signUp(String name, String email, String password, RoleRequest role) {
        return create(name, email, passwords.hash(password), null, role);
    }

    @Transactional
    public Session signUpWithGoogle(String name, String email, String googleSubject, RoleRequest role) {
        return create(name, email, null, googleSubject, role);
    }

    private Session create(String name, String email, String passwordHash, String googleSubject, RoleRequest role) {
        String normalized = normalize(email);
        if (accounts.findByEmail(normalized).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, EMAIL_TAKEN);
        }
        Account account = new Account("account_" + UUID.randomUUID(), normalized, name.strip(), passwordHash, googleSubject);
        try {
            accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) { // Another sign-up with this email finished first
            throw new ResponseStatusException(HttpStatus.CONFLICT, EMAIL_TAKEN);
        }
        return startSession(createRole(account.getId(), role));
    }

    /** Accepts an account's email, or the login of a demo or admin identity. */
    @Transactional
    public Session logIn(String login, String password) {
        Account account = accounts.findByEmail(normalize(login)).orElse(null);
        Identity identity = account == null
                ? identities.findByLogin(login).filter(Identity::isEnabled).orElse(null) : null;
        String hash = account != null ? account.getPasswordHash() : identity != null ? identity.getPasswordHash() : null;
        if (!passwords.matches(password, hash)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
        return account != null ? openAccount(account) : startSession(identity);
    }

    /** Continues in the role this person used last. */
    Session openAccount(Account account) {
        Identity latest = identities.findByAccountIdOrderByCreatedAt(account.getId()).stream()
                .filter(Identity::isEnabled)
                .max(Comparator.comparing(i -> i.getLastUsedAt() != null ? i.getLastUsedAt() : Instant.EPOCH))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));
        return startSession(latest);
    }

    @Transactional(readOnly = true)
    public Profile profile(String identityId) {
        Identity identity = identity(identityId);
        if (identity.getAccountId() == null) { // Demo, evaluation and admin identities
            return new Profile(identity.getId(), identity.getRole(),
                    identity.getLogin() != null ? identity.getLogin() : identity.getId(), null,
                    identity.getPasswordHash() != null, false, identity.getCreatedAt().toString(),
                    List.of(new RoleView(identity.getRole(), "APPROVED", null, null, null)));
        }
        Account account = accounts.findById(identity.getAccountId()).orElseThrow();
        List<RoleView> roles = identities.findByAccountIdOrderByCreatedAt(account.getId()).stream().map(this::view).toList();
        return new Profile(identity.getId(), identity.getRole(), account.getName(), account.getEmail(),
                account.getPasswordHash() != null, account.getGoogleSubject() != null,
                account.getCreatedAt().toString(), roles);
    }

    private RoleView view(Identity identity) {
        return applications.findById(identity.getId())
                .map(a -> new RoleView(identity.getRole(), a.getStatus().name(), a.getReason(), a.getVehicle(),
                        a.getRestaurantName() == null ? null
                                : new RestaurantDetails(a.getRestaurantName(), a.getLat(), a.getLng())))
                .orElseGet(() -> new RoleView(identity.getRole(), "APPROVED", null, null, null));
    }

    @Transactional
    public void rename(String identityId, String name) {
        accountOf(identityId).setName(name.strip());
    }

    @Transactional
    public void changePassword(String identityId, String currentPassword, String newPassword) {
        Account account = accountOf(identityId);
        if (account.getPasswordHash() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This account logs in with Google and has no password");
        }
        if (!passwords.matches(currentPassword, account.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The current password is wrong");
        }
        account.setPasswordHash(passwords.hash(newPassword));
    }

    /** Adds a role, or applies again after a rejection. */
    @Transactional
    public Session addRole(String identityId, RoleRequest request) {
        String accountId = accountOf(identityId).getId();
        Identity existing = identities.findByAccountIdAndRole(accountId, request.role()).orElse(null);
        if (existing == null) {
            return startSession(createRole(accountId, request));
        }
        boolean rejected = applications.findForUpdate(existing.getId())
                .filter(a -> a.getStatus() == PartnerApplication.Status.REJECTED).isPresent();
        if (!rejected) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your account already has this role");
        }
        applications.save(newApplication(existing.getId(), request));
        return startSession(existing);
    }

    @Transactional
    public Session switchRole(String identityId, Role role) {
        return identities.findByAccountIdAndRole(accountOf(identityId).getId(), role)
                .filter(Identity::isEnabled)
                .map(this::startSession)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Your account does not have this role"));
    }

    private Identity createRole(String accountId, RoleRequest request) {
        if (request.role() == Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Admin accounts cannot be created here");
        }
        String id = request.role().name().toLowerCase(Locale.ROOT) + "_" + UUID.randomUUID();
        PartnerApplication application = request.role() == Role.CUSTOMER ? null : newApplication(id, request);
        Identity identity;
        try {
            identity = identities.saveAndFlush(Identity.ofAccount(id, request.role(), accountId));
        } catch (DataIntegrityViolationException e) { // The same role was added at the same moment
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your account already has this role");
        }
        if (application != null) {
            applications.save(application);
        }
        return identity;
    }

    private static PartnerApplication newApplication(String identityId, RoleRequest request) {
        if (request.role() == Role.RIDER) {
            if (request.vehicle() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Riders need a vehicle");
            }
            return PartnerApplication.forRider(identityId, request.vehicle());
        }
        RestaurantDetails details = request.restaurant();
        if (details == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Restaurants need a name and location");
        }
        return PartnerApplication.forRestaurant(identityId, details.name().strip(), details.lat(), details.lng());
    }

    private Session startSession(Identity identity) {
        identity.markUsed();
        identities.save(identity);
        return new Session(tokens.issueUserToken(identity.getId(), identity.getRole(), identity.isReadOnly()),
                TokenService.USER_TOKEN_SECONDS);
    }

    private Identity identity(String id) {
        return identities.findById(id).filter(Identity::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account is not available"));
    }

    private Account accountOf(String identityId) {
        String accountId = identity(identityId).getAccountId();
        if (accountId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Demo and admin accounts cannot be changed");
        }
        return accounts.findById(accountId).orElseThrow();
    }

    static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
