package io.hyperraft.control.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.InputStream;

/**
 * Serves a thin same-origin Dashboard that uses only the public Admin API.
 */
final class AdminDashboardHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String resource = switch (path) {
                case "/dashboard", "/dashboard/" -> "/control/dashboard/index.html";
                case "/dashboard/app.js" -> "/control/dashboard/app.js";
                case "/dashboard/style.css" -> "/control/dashboard/style.css";
                default -> null;
            };
            if (resource == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            byte[] content;
            try (InputStream input = getClass().getResourceAsStream(resource)) {
                if (input == null) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                content = input.readAllBytes();
            }
            exchange.getResponseHeaders().set("Content-Type", resource.endsWith(".js")
                    ? "text/javascript; charset=utf-8" : resource.endsWith(".css")
                    ? "text/css; charset=utf-8" : "text/html; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'self'; script-src 'self'; style-src 'self'; "
                            + "connect-src 'self'; form-action 'none'; frame-ancestors 'none'");
            exchange.sendResponseHeaders(200, content.length);
            exchange.getResponseBody().write(content);
        } finally {
            exchange.close();
        }
    }
}
