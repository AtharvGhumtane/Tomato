package com.tomato.order.api;

import com.tomato.order.application.ReviewService;
import com.tomato.order.application.ReviewService.ReviewView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ReviewController {

    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    public record ReviewRequest(@Min(1) @Max(5) int stars, @Size(max = 500) String comment) {}

    public record VisibilityRequest(@NotNull Boolean hidden) {}

    @PostMapping("/orders/{id}/review")
    @ResponseStatus(HttpStatus.CREATED)
    public void create(@PathVariable String id, @Valid @RequestBody ReviewRequest req,
                       @RequestHeader("Authorization") String authorization,
                       @RequestAttribute String actorId, @RequestAttribute String actorRole) {
        reviews.create(id, actorId, actorRole, authorization, req.stars(), req.comment());
    }

    @GetMapping("/restaurants/{id}/reviews")
    public Map<String, List<ReviewView>> list(@PathVariable String id, @RequestAttribute String actorRole) {
        return Map.of("reviews", reviews.list(id, actorRole));
    }

    @PostMapping("/admin/reviews/{id}/visibility")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setHidden(@PathVariable String id, @Valid @RequestBody VisibilityRequest req,
                          @RequestAttribute String actorRole) {
        reviews.setHidden(id, req.hidden(), actorRole);
    }
}
