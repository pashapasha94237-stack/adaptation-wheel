package ru.pasha.adaptationwheel.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import ru.pasha.adaptationwheel.analysis.NeuralTransport;
import ru.pasha.adaptationwheel.server.NeuralAdvisorTest;

/** Own both fixed ports before making any request. Never fall through to a user's running service. */
public final class NeuralTransportTest {
    private static final String ROUTE = "/v1/chat/completions";
    private static final String ADVICE = """
            {"profile":"LIGHT","firstSeconds":12,"stepSeconds":25,"confidence":80}
            """;
    private static final String CONFIRMED = "{\"confirmed\":true}";
    private static final NeuralTransport.AttackFacts FACTS = NeuralTransport.AttackFacts.from(
            new AdaptationAnalysis.Decision(AdaptationProfile.MAGIC, StageDurations.defaults(AdaptationProfile.MAGIC),
                    74, "private-reason", 345, new AdaptationAnalysis.Memory(345, .2, .4, 0,
                    1L << AdaptationAnalysis.Evidence.PROJECTILE.ordinal()), true));

    public static void main(String[] args) throws Exception {
        NeuralAdvisorTest.run();
        var previous = ProxySelector.getDefault();
        var proxyCalls = new AtomicInteger();
        try (var gateway = new Fixture(9877); var local = new Fixture(9876)) {
            ProxySelector.setDefault(new ProxySelector() {
                @Override public List<Proxy> select(URI uri) {
                    proxyCalls.incrementAndGet();
                    return List.of(Proxy.NO_PROXY);
                }
                @Override public void connectFailed(URI uri, SocketAddress address, IOException failure) {
                    throw new AssertionError("Unexpected proxy connection", failure);
                }
            });
            var advisor = new NeuralTransport();
            var review = new NeuralTransport(true);
            invalidRequests(advisor, review);
            check(gateway.calls.get() == 0 && local.calls.get() == 0, "Invalid requests reached HTTP");

            gateway.reply(ADVICE);
            var advice = advisor.request(FACTS, true, 3);
            check(advice.profile() == AdaptationProfile.LIGHT && advice.timings().first() == 240,
                    "Gateway reply not used");
            var facts = gateway.payload("wheel-advisor", "json_schema");
            check(facts.keySet().equals(Set.of("localProfile", "localConfidence", "riskBand", "evidence"))
                            && facts.get("localProfile").getAsString().equals("MAGIC")
                            && facts.get("localConfidence").getAsInt() == 74
                            && facts.get("riskBand").getAsString().equals("LOW")
                            && facts.getAsJsonArray("evidence").toString().equals("[\"PROJECTILE\"]"),
                    "Gateway must receive only classification, confidence, a risk band and enum evidence");
            advisor.request(FACTS, false, 3);
            check(facts.equals(gateway.payload("wheel-advisor", "json_object")), "Schema mode changed data");

            local.reply(CONFIRMED);
            check(review.confirms("fixture:frost_bolt", AdaptationProfile.COLD, 3), "Missing local confirmation");
            var clue = local.payload("wheel-local", "json_schema");
            check(clue.keySet().equals(Set.of("projectile_id", "proposed_category"))
                            && clue.get("projectile_id").getAsString().equals("frost_bolt")
                            && clue.get("proposed_category").getAsString().equals("COLD"),
                    "Local review sent more than the name and proposed category");
            check(local.calls.get() == 1 && gateway.calls.get() == 2, "Requests crossed service boundaries");
            local.reply("{\"confirmed\":false,\"confirmed\":true}");
            expectFailure(IOException.class, () -> review.confirms("fixture:frost_bolt", AdaptationProfile.COLD, 3));
            local.reply("{\"confirmed\":true,\"extra\":false}");
            expectFailure(IOException.class, () -> review.confirms("fixture:frost_bolt", AdaptationProfile.COLD, 3));

            for (int code : new int[]{301, 302, 303, 307, 308}) {
                int before = gateway.calls.get() + local.calls.get();
                gateway.redirect(code, 9876);
                local.redirect(code, 9877);
                expectFailure(IOException.class, () -> advisor.request(FACTS, false, 3));
                expectFailure(IOException.class, () -> review.confirms("fixture:frost_bolt", AdaptationProfile.COLD, 3));
                check(gateway.calls.get() + local.calls.get() == before + 2, "HTTP redirect followed: " + code);
            }
            gateway.response = new Response(429, "", null, 0);
            expectFailure(IOException.class, () -> advisor.request(FACTS, false, 3));
            gateway.reply(ADVICE.replace(":12", ":-9"));
            expectFailure(IllegalArgumentException.class, () -> advisor.request(FACTS, false, 3));
            gateway.reply(ADVICE.replace(":12", ":12,\"firstSeconds\":600"));
            expectFailure(IllegalArgumentException.class, () -> advisor.request(FACTS, false, 3));
            gateway.reply("x".repeat(20_000));
            expectFailure(IOException.class, () -> advisor.request(FACTS, false, 3));
            gateway.response = new Response(200, completion(ADVICE), null, 3000);
            long start = System.nanoTime();
            expectFailure(TimeoutException.class, () -> advisor.request(FACTS, false, 1));
            check(System.nanoTime() - start < 2_500_000_000L, "Timeout did not bound the wait");
            check(proxyCalls.get() == 0, "Consulted the system proxy selector");
            gateway.checkRequests();
            local.checkRequests();
        } finally {
            ProxySelector.setDefault(previous);
        }
        System.out.println("NeuralTransportTest: fixed loopback routes, minimal payloads, no credentials, proxies or redirects, response limits and timeout passed.");
    }

    private static void invalidRequests(NeuralTransport advisor, NeuralTransport review) throws Exception {
        expectFailure(IllegalArgumentException.class, () -> review.request(FACTS, false, 1));
        expectFailure(IllegalArgumentException.class, () -> advisor.request(FACTS, false, 21));
        expectFailure(IllegalArgumentException.class, () -> advisor.confirms("fixture:frost_bolt", AdaptationProfile.COLD, 1));
        for (String id : List.of("https://example.invalid", "x:bad\nid", "x:a:b", "x:../frost", "x:" + "f".repeat(129))) {
            expectFailure(IllegalArgumentException.class, () -> review.confirms(id, AdaptationProfile.COLD, 1));
        }
    }

    private record Response(int code, String body, String location, int delayMillis) {}

    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        volatile JsonObject last;
        volatile Response response = new Response(500, "", null, 0);

        Fixture(int port) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        void reply(String content) { response = new Response(200, completion(content), null, 0); }

        void redirect(int code, int otherPort) {
            response = new Response(code, "", "http://127.0.0.1:" + otherPort + ROUTE, 0);
        }

        void handle(HttpExchange exchange) throws IOException {
            calls.incrementAndGet();
            var current = response;
            try {
                check(exchange.getRequestMethod().equals("POST") && exchange.getRequestURI().toString().equals(ROUTE),
                        "Wrong HTTP method or route");
                var headers = exchange.getRequestHeaders();
                for (String field : List.of("Authorization", "Proxy-Authorization", "Cookie", "X-API-Key"))
                    check(!headers.containsKey(field), "Unexpected header " + field);
                var text = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                check(!text.contains("private-reason") && !text.contains("fixture:"), "Private labels escaped");
                last = JsonParser.parseString(text).getAsJsonObject();
                check(last.keySet().equals(Set.of("model", "stream", "store", "max_completion_tokens", "messages", "response_format"))
                                && !last.get("stream").getAsBoolean() && !last.get("store").getAsBoolean(),
                        "Unexpected request fields, tools, streaming or storage");
                if (current.delayMillis() > 0) Thread.sleep(current.delayMillis());
                if (current.location() != null) exchange.getResponseHeaders().set("Location", current.location());
                byte[] bytes = current.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(current.code(), bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) exchange.getResponseBody().write(bytes);
            } catch (AssertionError | RuntimeException error) {
                failure.compareAndSet(null, error);
                exchange.sendResponseHeaders(500, -1);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        }

        JsonObject payload(String model, String format) {
            checkRequests();
            check(last != null && last.get("model").getAsString().equals(model), "Wrong model alias");
            check(last.getAsJsonObject("response_format").get("type").getAsString().equals(format), "Wrong output mode");
            var messages = last.getAsJsonArray("messages");
            check(messages.size() == 2, "Extra messages");
            return JsonParser.parseString(messages.get(1).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
        }

        void checkRequests() {
            if (failure.get() != null) throw new AssertionError("Unsafe HTTP request", failure.get());
        }

        @Override public void close() { server.stop(0); }
    }

    @FunctionalInterface
    private interface Request { void run() throws Exception; }

    private static void expectFailure(Class<? extends Exception> type, Request request) throws Exception {
        try {
            request.run();
        } catch (Exception failure) {
            Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
            if (type.isInstance(cause) || type == TimeoutException.class && cause instanceof java.net.http.HttpTimeoutException) return;
            throw new AssertionError("Unexpected failure, expected " + type.getSimpleName(), failure);
        }
        throw new AssertionError("Request succeeded, expected " + type.getSimpleName());
    }

    private static String completion(String content) {
        var message = new JsonObject();
        message.addProperty("content", content);
        var choice = new JsonObject();
        choice.addProperty("finish_reason", "stop");
        choice.add("message", message);
        var choices = new JsonArray();
        choices.add(choice);
        var result = new JsonObject();
        result.add("choices", choices);
        return result.toString();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
