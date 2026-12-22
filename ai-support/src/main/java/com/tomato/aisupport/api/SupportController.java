package com.tomato.aisupport.api;

import com.tomato.aisupport.application.SupportService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    public record AskRequest(@Size(max = 128) String order_id, @NotBlank @Size(max = 4000) String question) {}

    @PostMapping("/ask")
    public SupportService.SupportResponse ask(
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authHeader,
            @Valid @RequestBody AskRequest req,
            HttpServletRequest httpReq) {
        String actorRole = (String) httpReq.getAttribute("actorRole");
        return supportService.ask(req.order_id(), req.question(), actorRole, authHeader);
    }
}
