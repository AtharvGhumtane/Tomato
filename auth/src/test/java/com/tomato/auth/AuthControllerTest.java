package com.tomato.auth;

import com.tomato.auth.api.EvalActorController;
import com.tomato.auth.application.EvalProvisioningService;
import com.tomato.auth.application.TokenService;
import com.tomato.auth.domain.Role;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class AuthControllerTest {

    @Test
    void evalDisabledReturns404() {
        EvalProvisioningService svc = mock(EvalProvisioningService.class);
        EvalActorController controller = new EvalActorController(svc, false);
        EvalActorController.EvalActorsRequest req = new EvalActorController.EvalActorsRequest(
                1, 1, 1, new EvalActorController.NearPoint(19.076, 72.8777), 2);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.provisionActors(null, req));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void evalRidersCarryTwoOrdersUnlessToldOtherwise() {
        var near = new EvalActorController.NearPoint(19.076, 72.8777);
        assertEquals(2, new EvalActorController.EvalActorsRequest(1, 1, 1, near, null).rider_capacity());
        assertEquals(5, new EvalActorController.EvalActorsRequest(1, 1, 1, near, 5).rider_capacity());
    }

    @Test
    void tokenServiceIssuesUserAndServiceTokens() {
        TokenService tokenService = new TokenService("/nonexistent/user.pem", "/nonexistent/svc.pem");
        String userToken = tokenService.issueUserToken("customer_1", Role.CUSTOMER);
        String serviceToken = tokenService.issueServiceToken("eval:provision");

        assertNotNull(userToken);
        assertEquals(3, userToken.split("\\.").length);
        assertNotNull(serviceToken);
        assertEquals(3, serviceToken.split("\\.").length);
    }
}
