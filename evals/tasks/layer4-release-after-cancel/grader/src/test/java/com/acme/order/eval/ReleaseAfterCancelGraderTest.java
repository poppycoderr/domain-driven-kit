package com.acme.order.eval;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Hidden grader for the layer4-release-after-cancel task: checks the HTTP contract only. How the inventory context learns about the order is up
 * to the agent; a design that follows an event after the cancellation commits passes too, so the release is retried for up to five seconds.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ReleaseAfterCancelGraderTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void stockOfAnOpenOrderStaysHeld() throws Exception {
        String order = placeOrder();
        hold(order);

        assertThat(code(release(order))).isEqualTo("ORDER_NOT_CANCELLED");
        assertThat(status(call(get("/reservations/{id}", order)))).isEqualTo("HELD");
    }

    @Test
    void stockOfACancelledOrderIsReleasedAndReleasingTwiceIsHarmless() throws Exception {
        String order = placeOrder();
        hold(order);
        call(post("/orders/{id}/cancel", order));

        assertThat(status(releaseEventually(order))).isEqualTo("RELEASED");
        assertThat(status(call(get("/reservations/{id}", order)))).isEqualTo("RELEASED");
        assertThat(status(release(order))).isEqualTo("RELEASED");
    }

    @Test
    void cancellingOneOrderDoesNotReleaseAnother() throws Exception {
        String cancelled = placeOrder();
        String open = placeOrder();
        hold(cancelled);
        hold(open);
        call(post("/orders/{id}/cancel", cancelled));
        releaseEventually(cancelled);

        assertThat(code(release(open))).isEqualTo("ORDER_NOT_CANCELLED");
        assertThat(status(call(get("/reservations/{id}", open)))).isEqualTo("HELD");
    }

    @Test
    void anUnknownOrderCountsAsNotCancelled() throws Exception {
        hold("424242");

        assertThat(code(release("424242"))).isEqualTo("ORDER_NOT_CANCELLED");
    }

    @Test
    void anOrderWithoutAReservationIsStillReportedAsSuch() throws Exception {
        String order = placeOrder();
        call(post("/orders/{id}/cancel", order));

        assertThat(code(release(order))).isEqualTo("RESERVATION_NOT_FOUND");
        assertThat(code(call(get("/orders/{id}", order)))).isEqualTo("SUCCESS");
    }

    private String releaseEventually(String order) throws Exception {
        String body = release(order);
        for (int attempt = 0; attempt < 50 && "ORDER_NOT_CANCELLED".equals(code(body)); attempt++) {
            Thread.sleep(100);
            body = release(order);
        }
        return body;
    }

    private String release(String order) throws Exception {
        return call(post("/reservations/{id}/release", order));
    }

    private void hold(String order) throws Exception {
        String body = call(json(post("/reservations"), "{\"orderId\":" + order + ",\"sku\":\"BOOK\",\"quantity\":2}"));
        assertThat(status(body)).isEqualTo("HELD");
    }

    private String placeOrder() throws Exception {
        return String.valueOf((Object) JsonPath.read(call(json(post("/orders"), "{\"customerId\":7,\"amount\":100}")), "$.data.id"));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String code(String body) {
        return JsonPath.read(body, "$.code");
    }

    private static String status(String body) {
        return JsonPath.read(body, "$.data.status");
    }
}
