package com.tomato.auth.api;

import com.tomato.auth.application.AccountService;
import com.tomato.auth.application.AccountService.*;
import com.tomato.auth.application.TokenService;
import com.tomato.auth.domain.PartnerApplication.Vehicle;
import com.tomato.auth.domain.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AccountController {

    private final AccountService accounts;
    private final TokenService tokens;

    public AccountController(AccountService accounts, TokenService tokens) {
        this.accounts = accounts;
        this.tokens = tokens;
    }

    public record LoginRequest(@NotBlank String login, @NotBlank String password) {}

    public record SignUpRequest(
            @NotBlank @Size(max = 80) String name,
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @Size(min = 8, max = 72) String password,
            @NotNull Role role, Vehicle vehicle, @Valid RestaurantDetails restaurant) {}

    public record NameRequest(@NotBlank @Size(max = 80) String name) {}

    public record PasswordRequest(@NotBlank String current_password,
                                  @NotNull @Size(min = 8, max = 72) String new_password) {}

    public record SwitchRequest(@NotNull Role role) {}

    @PostMapping("/login")
    public Session logIn(@Valid @RequestBody LoginRequest req) {
        return accounts.logIn(req.login(), req.password());
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public Session signUp(@Valid @RequestBody SignUpRequest req) {
        return accounts.signUp(req.name(), req.email(), req.password(),
                new RoleRequest(req.role(), req.vehicle(), req.restaurant()));
    }

    @GetMapping("/me")
    public Profile me(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return accounts.profile(tokens.readUserToken(authorization).id());
    }

    @PostMapping("/me")
    public Profile rename(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization, @Valid @RequestBody NameRequest req) {
        String id = tokens.readUserToken(authorization).id();
        accounts.rename(id, req.name());
        return accounts.profile(id);
    }

    @PostMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                               @Valid @RequestBody PasswordRequest req) {
        accounts.changePassword(tokens.readUserToken(authorization).id(), req.current_password(), req.new_password());
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    public Session addRole(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization, @Valid @RequestBody RoleRequest req) {
        return accounts.addRole(tokens.readUserToken(authorization).id(), req);
    }

    @PostMapping("/switch")
    public Session switchRole(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization, @Valid @RequestBody SwitchRequest req) {
        return accounts.switchRole(tokens.readUserToken(authorization).id(), req.role());
    }
}
