package com.tomato.dispatch.api;

import com.tomato.dispatch.application.DispatchService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/orders")
public class InternalAssignmentController {

    private final DispatchService dispatchService;

    public InternalAssignmentController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping("/{id}/assignment")
    public DispatchService.AssignmentView getAssignment(@PathVariable String id, HttpServletRequest req) {
        String scope = (String) req.getAttribute("serviceScope");
        if (!"assignment:read".equals(scope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Missing assignment:read scope");
        }
        return dispatchService.getActiveAssignment(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No active assignment for order"));
    }
}
