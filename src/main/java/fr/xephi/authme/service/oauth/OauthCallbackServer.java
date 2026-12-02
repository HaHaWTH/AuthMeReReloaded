package fr.xephi.authme.service.oauth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local callback the player's browser is redirected to.
 */
final class OauthCallbackServer {

    private final HttpServer server;
    private final ExecutorService executor;
    private final String path;

    private OauthCallbackServer(HttpServer server, ExecutorService executor, String path) {
        this.server = server;
        this.executor = executor;
        this.path = path;
    }

    static OauthCallbackServer start(String host, int port, String path, Handler handler) throws IOException {
        ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "authme-oauth-callback");
            thread.setDaemon(true);
            return thread;
        });
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        OauthCallbackServer callback = new OauthCallbackServer(server, executor, path);
        server.createContext(path, exchange -> callback.handle(exchange, handler));
        server.setExecutor(executor);
        server.start();
        return callback;
    }

    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange, Handler handler) throws IOException {
        try {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                respond(exchange, 405, "Method not allowed.");
                return;
            }
            if (!path.equals(exchange.getRequestURI().getPath())) {
                respond(exchange, 404, "Not found.");
                return;
            }
            Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
            Page page = handler.handle(query.get("code"), query.get("state"), query.get("error"));
            respond(exchange, page.status, page.body);
        } catch (RuntimeException ex) {
            respond(exchange, 500, "The login could not be completed.");
        } finally {
            exchange.close();
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new HashMap<>();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String part : query.split("&")) {
            int separator = part.indexOf('=');
            if (separator <= 0) {
                continue;
            }
            params.put(decode(part.substring(0, separator)), decode(part.substring(separator + 1)));
        }
        return params;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    interface Handler {
        Page handle(String code, String state, String error);
    }

    static final class Page {
        final int status;
        final String body;

        Page(int status, String body) {
            this.status = status;
            this.body = "<!DOCTYPE html><html><body><p>" + body + "</p></body></html>";
        }
    }
}
