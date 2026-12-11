package io.github.qa.perf;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import io.github.qa.core.Config;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

/**
 * Нагрузочный сценарий CRUD бронирования для Restful-Booker.
 *
 * <p>Параметры (через -D):
 * <ul>
 *   <li>{@code users} — сколько пользователей стартует за время разгона (по умолчанию 5)</li>
 *   <li>{@code rampSeconds} — длительность разгона в секундах (по умолчанию 30)</li>
 *   <li>{@code p95Ms} — допустимый 95-й перцентиль ответа, мс (по умолчанию 3000)</li>
 * </ul>
 * Base URL и учётные данные берутся из того же YAML, что и API-тесты ({@code -Denv=dev|stage}).
 */
public class BookingSimulation extends Simulation {

    private static final int USERS = Integer.getInteger("users", 5);
    private static final int RAMP_SECONDS = Integer.getInteger("rampSeconds", 30);
    private static final int P95_MS = Integer.getInteger("p95Ms", 3000);

    private final HttpProtocolBuilder httpProtocol = http
            .baseUrl(Config.apiBaseUrl())
            .acceptHeader("application/json")
            .contentTypeHeader("application/json")
            .userAgentHeader("booking-qa-gatling");

    /** Уникальные данные бронирования для каждого виртуального пользователя. */
    private static final Iterator<Map<String, Object>> BOOKINGS = Stream.generate(() -> Map.<String, Object>of(
            "firstName", "Perf",
            "lastName", "User-" + UUID.randomUUID().toString().substring(0, 8),
            "totalPrice", ThreadLocalRandom.current().nextInt(50, 500)
    )).iterator();

    private static final String BOOKING_BODY = """
            {
              "firstname": "#{firstName}",
              "lastname": "#{lastName}",
              "totalprice": #{totalPrice},
              "depositpaid": true,
              "bookingdates": {"checkin": "2027-01-10", "checkout": "2027-01-15"},
              "additionalneeds": "Breakfast"
            }""";

    private final ChainBuilder auth = exec(http("POST /auth")
            .post("/auth")
            .body(StringBody("{\"username\":\"%s\",\"password\":\"%s\"}"
                    .formatted(Config.get("api.user"), Config.get("api.password"))))
            .check(status().is(200), jmesPath("token").saveAs("token")));

    private final ChainBuilder create = feed(BOOKINGS).exec(http("POST /booking")
            .post("/booking")
            .body(StringBody(BOOKING_BODY))
            .check(status().is(200), jmesPath("bookingid").ofInt().saveAs("bookingId")));

    private final ChainBuilder read = exec(http("GET /booking/{id}")
            .get("/booking/#{bookingId}")
            .check(status().is(200), jmesPath("lastname").isEL("#{lastName}")));

    private final ChainBuilder update = exec(http("PUT /booking/{id}")
            .put("/booking/#{bookingId}")
            .header("Cookie", "token=#{token}")
            .body(StringBody(BOOKING_BODY))
            .check(status().is(200)));

    private final ChainBuilder delete = exec(http("DELETE /booking/{id}")
            .delete("/booking/#{bookingId}")
            .header("Cookie", "token=#{token}")
            .check(status().is(201)));

    private final ScenarioBuilder bookingCrud = scenario("Booking CRUD")
            .exec(auth)
            .pause(Duration.ofMillis(500))
            .exec(create)
            .pause(Duration.ofMillis(500))
            .exec(read)
            .pause(Duration.ofMillis(500))
            .exec(update)
            .pause(Duration.ofMillis(500))
            .exec(delete);

    {
        setUp(bookingCrud.injectOpen(rampUsers(USERS).during(Duration.ofSeconds(RAMP_SECONDS))))
                .protocols(httpProtocol)
                .assertions(
                        global().failedRequests().percent().lt(1.0),
                        global().responseTime().percentile(95.0).lt(P95_MS));
    }
}
