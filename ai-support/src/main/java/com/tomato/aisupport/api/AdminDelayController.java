package com.tomato.aisupport.api;

import com.tomato.aisupport.application.SupportService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/orders")
public class AdminDelayController {

    private final SupportService supportService;

    public AdminDelayController(SupportService supportService) {
        this.supportService = supportService;
    }

    @GetMapping("/{id}/delay-category")
    public SupportService.DelayCategoryResponse delayCategory(
            @PathVariable String id,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authHeader,
            HttpServletRequest httpReq) {
        String actorRole = (String) httpReq.getAttribute("actorRole");
        return supportService.delayCategory(id, actorRole, authHeader);
    }
}
