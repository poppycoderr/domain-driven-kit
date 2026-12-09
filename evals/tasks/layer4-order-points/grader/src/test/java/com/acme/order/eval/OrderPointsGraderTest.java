package com.acme.order.eval;

import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Hidden grader for the layer4-order-points task. It checks the HTTP contract only, so a refund made in the same transaction as the
 * cancellation and one made by an event subscriber afterwards both pass; points are read again until they settle or five seconds pass.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OrderPointsGraderTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void pointsAreSpentWhenAnOrderIsPlacedAndRefundedOnceWhenItIsCancelled() throws Exception {
        String member = register(500);

        String placed = body(placeOrder(member, 1000, "200").andExpect(status().isOk()));
        assertThat(text(placed, "$.data.points")).isEqualTo("200");
        String order = text(placed, "$.data.id");
        assertThat(text(body(mockMvc.perform(get("/orders/{id}", order))), "$.data.points")).isEqualTo("200");
        assertPoints(member, "300");

        String cancelled = body(mockMvc.perform(post("/orders/{id}/cancel", order)));
        assertThat(text(cancelled, "$.data.status")).isEqualTo("CANCELLED");
        assertThat(text(cancelled, "$.data.points")).isEqualTo("200");
        assertPoints(member, "500");

        mockMvc.perform(post("/orders/{id}/cancel", order)).andExpect(jsonPath("$.code").value("ORDER_NOT_CANCELLABLE"));
        Thread.sleep(200);
        assertPoints(member, "500");
    }

    @Test
    void eachCancelledOrderRefundsOnlyItsOwnPoints() throws Exception {
        String member = register(500);
        String first = text(body(placeOrder(member, 1000, "100")), "$.data.id");
        placeOrder(member, 1000, "150").andExpect(status().isOk());
        assertPoints(member, "250");

        mockMvc.perform(post("/orders/{id}/cancel", first)).andExpect(status().isOk());
        assertPoints(member, "350");
    }

    @Test
    void aMemberCannotSpendMorePointsThanTheyHave() throws Exception {
        String member = register(100);

        placeOrder(member, 1000, "101").andExpect(jsonPath("$.code").value("INSUFFICIENT_POINTS"));
        assertPoints(member, "100");

        placeOrder(member, 1000, "100").andExpect(status().isOk());
        assertPoints(member, "0");
    }

    @Test
    void spendingPointsNeedsAMemberButAnOrderWithoutPointsDoesNot() throws Exception {
        placeOrder("424242", 1000, "10").andExpect(jsonPath("$.code").value("MEMBER_NOT_FOUND"));
        mockMvc.perform(get("/members/{id}", 424242)).andExpect(jsonPath("$.code").value("MEMBER_NOT_FOUND"));

        String withoutPoints = body(placeOrder("424242", 1000, null).andExpect(status().isOk()));
        assertThat(text(withoutPoints, "$.data.points")).isEqualTo("0");
        String cancelled = body(mockMvc.perform(post("/orders/{id}/cancel", text(withoutPoints, "$.data.id"))));
        assertThat(text(cancelled, "$.data.status")).isEqualTo("CANCELLED");

        placeOrder("424242", 1000, "0").andExpect(status().isOk());
    }

    @Test
    void negativePointsAreRejected() throws Exception {
        String member = register(100);
        placeOrder(member, 1000, "-1").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertPoints(member, "100");

        mockMvc.perform(post("/members").contentType(MediaType.APPLICATION_JSON).content("{\"points\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private String register(long points) throws Exception {
        String response = body(mockMvc.perform(post("/members").contentType(MediaType.APPLICATION_JSON).content("{\"points\":" + points + "}"))
                .andExpect(status().isOk()));
        assertThat(text(response, "$.data.points")).isEqualTo(String.valueOf(points));
        return text(response, "$.data.id");
    }

    private ResultActions placeOrder(String customerId, long amount, String points) throws Exception {
        String json = "{\"customerId\":" + customerId + ",\"amount\":" + amount + (points == null ? "" : ",\"points\":" + points) + "}";
        return mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void assertPoints(String member, String expected) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(5));
        String actual = points(member);
        while (!expected.equals(actual) && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
            actual = points(member);
        }
        assertThat(actual).as("points of member %s", member).isEqualTo(expected);
    }

    private String points(String member) throws Exception {
        return text(body(mockMvc.perform(get("/members/{id}", member))), "$.data.points");
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private static String text(String json, String path) {
        try {
            Object value = JsonPath.read(json, path);
            return value == null ? null : String.valueOf(value);
        } catch (PathNotFoundException e) {
            return null;
        }
    }
}
