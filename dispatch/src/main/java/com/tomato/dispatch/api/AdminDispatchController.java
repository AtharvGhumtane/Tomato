package com.tomato.dispatch.api;

import com.tomato.dispatch.application.SurgeMonitor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/dispatch")
public class AdminDispatchController {

    private final SurgeMonitor surgeMonitor;

    public AdminDispatchController(SurgeMonitor surgeMonitor) {
        this.surgeMonitor = surgeMonitor;
    }

    @GetMapping("/surge")
    public Map<String, List<SurgeMonitor.Area>> surge(HttpServletRequest req) {
        if (!"ADMIN".equals(req.getAttribute("actorRole"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required");
        }
        return Map.of("areas", surgeMonitor.areas());
    }
}
