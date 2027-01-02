package com.apiarena.notificationservice.websocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.websocket.server.WsSci;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

import com.apiarena.notificationservice.config.IJwtService;

import io.jsonwebtoken.Jwts;

/** Real handshakes against an embedded Tomcat with only the WebSocket classes: no database, Kafka or Redis. */
class NotificationWebSocketHandshakeTest {

    private static final String TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJ1c2VySWQiOjd9.a-b_c";
    private static final String SITE = "https://apiarena.net";

    @TempDir
    static Path baseDir;

    private static Tomcat tomcat;
    private static AnnotationConfigWebApplicationContext context;

    @BeforeAll
    static void start() throws Exception {
        IJwtService jwt = mock(IJwtService.class);
        when(jwt.isTokenValid(TOKEN)).thenReturn(true);
        when(jwt.extractAllClaims(TOKEN)).thenReturn(Jwts.claims().add("userId", 7).build());

        context = new AnnotationConfigWebApplicationContext();
        context.addBeanFactoryPostProcessor(factory -> factory.registerSingleton("jwtService", jwt));
        context.register(
                NotificationWebSocketConfig.class, NotificationWebSocketHandler.class, JwtWsHandshakeInterceptor.class);

        tomcat = new Tomcat();
        tomcat.setBaseDir(baseDir.toString());
        tomcat.setPort(0);
        tomcat.getConnector().setProperty("address", "127.0.0.1");
        Context app = tomcat.addContext("", baseDir.toString());
        app.addServletContainerInitializer(new WsSci(), null);
        Tomcat.addServlet(app, "dispatcher", new DispatcherServlet(context)).setLoadOnStartup(1);
        app.addServletMappingDecoded("/", "dispatcher");
        tomcat.start();
    }

    @AfterAll
    static void stop() throws Exception {
        tomcat.stop();
        tomcat.destroy();
    }

    @Test
    void siteOriginConnectsAndReceivesItsNotifications() throws Exception {
        CompletableFuture<String> received = new CompletableFuture<>();
        WebSocket socket = connect(SITE, "", received, NotificationWebSocketHandler.SUB_PROTOCOL, TOKEN);

        assertEquals(NotificationWebSocketHandler.SUB_PROTOCOL, socket.getSubprotocol());
        NotificationWebSocketHandler handler = context.getBean(NotificationWebSocketHandler.class);
        // The client may see the handshake finish just before the server registers the session.
        for (int i = 0; i < 50 && !received.isDone(); i++) {
            handler.sendToUser(7L, "hello");
            Thread.sleep(20);
        }
        assertEquals("hello", received.get(1, TimeUnit.SECONDS));
        socket.abort();
    }

    @Test
    void rejectsOtherOriginsAndMissingOrInvalidTokens() {
        assertRejected("https://evil.example", "", NotificationWebSocketHandler.SUB_PROTOCOL, TOKEN);
        assertRejected(SITE, "", NotificationWebSocketHandler.SUB_PROTOCOL);
        assertRejected(SITE, "", NotificationWebSocketHandler.SUB_PROTOCOL, "not-a-valid-token");
    }

    @Test
    void tokenInTheUrlIsNotAccepted() {
        assertRejected(SITE, "?access_token=" + TOKEN, NotificationWebSocketHandler.SUB_PROTOCOL);
    }

    private static void assertRejected(String origin, String query, String protocol, String... more) {
        CompletionException e = assertThrows(
                CompletionException.class, () -> connect(origin, query, new CompletableFuture<>(), protocol, more));
        assertEquals(WebSocketHandshakeException.class, e.getCause().getClass());
    }

    private static WebSocket connect(
            String origin, String query, CompletableFuture<String> received, String protocol, String... more) {
        int port = tomcat.getConnector().getLocalPort();
        return HttpClient.newHttpClient().newWebSocketBuilder()
                .header("Origin", origin)
                .subprotocols(protocol, more)
                .buildAsync(
                        URI.create("ws://127.0.0.1:" + port + NotificationWebSocketConfig.WS_PATH + query),
                        new WebSocket.Listener() {
                            @Override
                            public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                                received.complete(data.toString());
                                return WebSocket.Listener.super.onText(socket, data, last);
                            }
                        })
                .join();
    }
}
