package com.tomato.auth.api;

import com.tomato.auth.application.PartnerApprovalService;
import com.tomato.auth.application.PartnerApprovalService.ApplicationView;
import com.tomato.auth.application.TokenService;
import com.tomato.auth.domain.PartnerApplication.Status;
import com.tomato.auth.domain.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/applications")
public class AdminApplicationController {

    private final PartnerApprovalService approvals;
    private final TokenService tokens;

    public AdminApplicationController(PartnerApprovalService approvals, TokenService tokens) {
        this.approvals = approvals;
        this.tokens = tokens;
    }

    public record DecisionRequest(@NotNull Boolean approve, @Size(max = 300) String reason) {}

    @GetMapping
    public Map<String, List<ApplicationView>> list(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                                   @RequestParam(defaultValue = "PENDING") Status status) {
        boolean readOnly = requireAdmin(authorization).readOnly();
        List<ApplicationView> applications = approvals.list(status);
        return Map.of("applications", readOnly
                ? applications.stream().map(ApplicationView::withHiddenEmail).toList() : applications);
    }

    @PostMapping("/{id}/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization, @PathVariable String id,
                       @Valid @RequestBody DecisionRequest req) {
        approvals.decide(id, req.approve(), req.reason(), requireAdmin(authorization).id());
    }

    private TokenService.Actor requireAdmin(String authorization) {
        TokenService.Actor actor = tokens.readUserToken(authorization);
        if (actor.role() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only admins can review applications");
        }
        return actor;
    }
}
