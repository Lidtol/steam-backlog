package io.github.lidtol.steambacklog.steam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.lidtol.steambacklog.exception.ApiException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;

/**
 * Si la tienda no responde, la petición tiene que acabar con un 502 en vez de quedarse colgada (y con ella toda la
 * cola). Se usa el RestClient.Builder de Spring, el mismo que reciben los clientes de verdad, para comprobar que la
 * configuración de timeouts les llega. El límite se baja a 300 ms para que el test sea rápido.
 */
@SpringBootTest(properties = {"steam.api-key=", "spring.http.clients.read-timeout=300ms"})
@ActiveProfiles("offline")
class StoreClientTimeoutTests {

    @Autowired
    RestClient.Builder http;

    /** Servidor que acepta la petición y no responde hasta que acaba el test. */
    private HttpServer silent;
    private final CountDownLatch end = new CountDownLatch(1);

    @BeforeEach
    void startSilentServer() throws Exception {
        silent = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        silent.createContext("/", exchange -> {
            try {
                end.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        silent.start();
    }

    @AfterEach
    void stopSilentServer() {
        end.countDown();
        silent.stop(0);
    }

    @Test
    void siLaTiendaNoRespondeFallaConUn502ATiempo() {
        StoreClient store = new StoreClient(http);
        String url = "http://127.0.0.1:" + silent.getAddress().getPort() + "/api/appdetails";

        long start = System.nanoTime();
        assertThatThrownBy(() -> store.get(url, Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(502));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    /** Lo importante del timeout: que la cola no se quede ocupada y la siguiente petición sí se atienda. */
    @Test
    void trasUnTimeoutLaColaSigue() throws Exception {
        HttpServer ok = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ok.createContext("/", exchange -> {
            byte[] body = "{}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        ok.start();
        try {
            StoreClient store = new StoreClient(http);
            assertThatThrownBy(() -> store.get("http://127.0.0.1:" + silent.getAddress().getPort() + "/", Map.of()))
                    .isInstanceOf(ApiException.class);
            assertThat(store.get("http://127.0.0.1:" + ok.getAddress().getPort() + "/", Map.of()).body()).isEqualTo("{}");
        } finally {
            ok.stop(0);
        }
    }
}
