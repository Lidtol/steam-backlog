package io.github.lidtol.steambacklog.steam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.github.lidtol.steambacklog.exception.ApiException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * La cola de la tienda: qué pasa cuando Steam limita las peticiones (429) y cuando responde con error. Sin Spring:
 * {@link StoreClient} solo necesita un RestClient.Builder, y {@link MockRestServiceServer} hace de tienda. Los
 * timeouts se prueban aparte, con un servidor de verdad que no responde ({@link StoreClientTimeoutTests}).
 */
class StoreClientTests {

    private static final String URL = "https://store.steampowered.com/api/appdetails?appids=620&l=english";

    private MockRestServiceServer store;
    private StoreClient client;

    @BeforeEach
    void fakeStore() {
        RestClient.Builder http = RestClient.builder();
        store = MockRestServiceServer.bindTo(http).build();
        client = new StoreClient(http);
    }

    @AfterEach
    void onlyTheExpectedRequests() {
        store.verify(); // falla si se llegó a pedir algo que no se esperaba, o si faltó alguna petición
    }

    @Test
    void devuelveElCuerpoYPasaLasCabeceras() {
        store.expect(requestTo(URL))
                .andExpect(header("Cookie", "birthtime=1"))
                .andRespond(withSuccess("{\"620\": {\"success\": true}}", MediaType.APPLICATION_JSON));

        StoreClient.Response r = client.get(URL, Map.of("Cookie", "birthtime=1"));

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body()).isEqualTo("{\"620\": {\"success\": true}}");
    }

    @Test
    void un429DevuelveCuantoEsperarSegunSteam() {
        store.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "120"));

        assertThatThrownBy(() -> client.get(URL, Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(429);
                    assertThat(e.retryAfter()).isEqualTo(120);
                });
    }

    /** Sin Retry-After (o con algo que no es un número) se esperan 5 minutos: lo que dura la ventana de Steam. */
    @Test
    void un429SinRetryAfterBloqueaCincoMinutos() {
        store.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> client.get(URL, Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.retryAfter()).isEqualTo(300));
    }

    @Test
    void un429ConUnRetryAfterRaroTambienBloqueaCincoMinutos() {
        store.expect(requestTo(URL))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "Wed, 21 Oct 2026 07:28:00 GMT"));
        assertThatThrownBy(() -> client.get(URL, Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.retryAfter()).isEqualTo(300));
    }

    /**
     * Tras un 429 se para toda la cola, no solo esa petición: las siguientes fallan al momento con lo que queda de
     * espera y sin llegar a la tienda (si no, insistir alargaría el bloqueo). {@code verify()} comprueba que la
     * tienda solo recibió la primera.
     */
    @Test
    void trasUn429LasDemasPeticionesNiSeHacen() {
        store.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60"));
        assertThatThrownBy(() -> client.get(URL, Map.of())).isInstanceOf(ApiException.class);

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get("https://store.steampowered.com/app/440/?l=english", Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(429);
                    assertThat(e.retryAfter()).isBetween(1, 60);
                });
        // falla sin esperar su turno en la cola: no tiene sentido esperar 1,6 s para no pedir nada
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void unErrorDeLaTiendaEsUn502() {
        store.expect(requestTo(URL)).andRespond(withServerError());
        assertThatThrownBy(() -> client.get(URL, Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(502);
                    assertThat(e.getMessage()).isEqualTo("La tienda respondió 500");
                });
    }

    /** Un 404 tampoco se da por bueno: el que llama guardaría una página de error como si fueran datos. */
    @Test
    void un404TambienEsUn502() {
        store.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.get(URL, Map.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(502));
    }

    /** Un error que no es un 429 no bloquea la cola: la siguiente petición se hace (esperando su turno). */
    @Test
    void unErrorNoBloqueaLasSiguientes() {
        store.expect(requestTo(URL)).andRespond(withServerError());
        store.expect(requestTo(URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.get(URL, Map.of())).isInstanceOf(ApiException.class);
        long start = System.nanoTime();
        assertThat(client.get(URL, Map.of()).body()).isEqualTo("{}");
        // y respeta el hueco entre peticiones aunque la anterior fallara
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(1000));
    }
}
