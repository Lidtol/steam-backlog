package io.github.lidtol.steambacklog.auth;

import static io.github.lidtol.steambacklog.auth.SteamLogin.ENDPOINT;
import static io.github.lidtol.steambacklog.auth.SteamLogin.OPENID_NS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * El inicio de sesión con Steam de verdad, sin Spring y sin red: {@link MockRestServiceServer} hace de Steam.
 *
 * <p>Es la puerta de entrada de la aplicación, así que se prueba cada motivo de rechazo. Las comprobaciones locales
 * (modo, dirección de vuelta, servidor, campos firmados, formato del SteamID) rechazan sin llegar a preguntar a
 * Steam; solo una respuesta que las pasa todas se manda a {@code check_authentication}.
 */
@ExtendWith(OutputCaptureExtension.class)
class SteamOpenIdLoginTests {

    private static final String RETURN_TO = "https://backlog.example/api/auth/steam/callback";
    private static final String STEAMID = "76561198000000001";

    private MockRestServiceServer steam;
    private SteamOpenIdLogin login;

    @BeforeEach
    void fakeSteam() {
        RestClient.Builder http = RestClient.builder();
        steam = MockRestServiceServer.bindTo(http).build();
        login = new SteamOpenIdLogin(http);
    }

    @AfterEach
    void onlyTheExpectedRequests() {
        steam.verify();
    }

    /** Lo que manda Steam al volver de un inicio de sesión correcto. */
    private static Map<String, String> valid() {
        Map<String, String> p = new HashMap<>();
        p.put("openid.ns", OPENID_NS);
        p.put("openid.mode", "id_res");
        p.put("openid.op_endpoint", ENDPOINT);
        p.put("openid.claimed_id", "https://steamcommunity.com/openid/id/" + STEAMID);
        p.put("openid.identity", "https://steamcommunity.com/openid/id/" + STEAMID);
        p.put("openid.return_to", RETURN_TO);
        p.put("openid.response_nonce", "2026-12-13T10:00:00Zabc");
        p.put("openid.assoc_handle", "1234567890");
        p.put("openid.signed", "signed,op_endpoint,claimed_id,identity,return_to,response_nonce,assoc_handle");
        p.put("openid.sig", "firma");
        return p;
    }

    @Test
    void laUrlDeLoginLlevaLaVueltaCodificada() {
        URI url = login.loginUrl("https://backlog.example", RETURN_TO + "?a=1&b=2");

        assertThat(url.toString()).startsWith(ENDPOINT + "?")
                .contains("openid.mode=checkid_setup")
                .contains("openid.return_to=https%3A%2F%2Fbacklog.example%2Fapi%2Fauth%2Fsteam%2Fcallback%3Fa%3D1%26b%3D2");
    }

    /** Se le pregunta a Steam si la firma es suya, con openid.mode cambiado a check_authentication. */
    @Test
    void siSteamConfirmaLaFirmaDevuelveElSteamId() {
        steam.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().formDataContains(Map.of("openid.mode", "check_authentication", "openid.sig", "firma")))
                .andRespond(withSuccess("ns:" + OPENID_NS + "\nis_valid:true\n", MediaType.TEXT_PLAIN));

        assertThat(login.verify(valid(), RETURN_TO)).contains(STEAMID);
    }

    @Test
    void siSteamNoConfirmaLaFirmaNoHaySesion(CapturedOutput log) {
        steam.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess("ns:" + OPENID_NS + "\nis_valid:false\n", MediaType.TEXT_PLAIN));

        assertThat(login.verify(valid(), RETURN_TO)).isEmpty();
        assertThat(log).contains("Steam no ha confirmado la firma").doesNotContain(STEAMID);
    }

    /** Steam caído: no hay sesión, y el motivo queda en el log como WARN. */
    @Test
    void siSteamFallaNoHaySesionYQuedaEnElLog(CapturedOutput log) {
        steam.expect(requestTo(ENDPOINT)).andRespond(withServerError());

        assertThat(login.verify(valid(), RETURN_TO)).isEmpty();
        assertThat(log).contains("WARN").contains("No he podido comprobar el inicio de sesión con Steam");
    }

    /** Cada uno de estos cambios hace que se rechace sin preguntar a Steam. */
    @ParameterizedTest
    @ValueSource(strings = {
            "openid.mode=cancel",
            "openid.mode=",
            "openid.return_to=https://otra-web.example/callback",
            "openid.op_endpoint=https://steamcommunity.com.evil.example/openid/login",
            "openid.signed=signed,op_endpoint,identity,return_to",
            "openid.claimed_id=https://steamcommunity.com/openid/id/123",
            "openid.claimed_id=https://evil.example/openid/id/76561198000000001",
    })
    void unaRespuestaManipuladaSeRechazaSinPreguntarASteam(String change) {
        steam.expect(never(), requestTo(ENDPOINT));
        Map<String, String> params = valid();
        String[] kv = change.split("=", 2);
        params.put(kv[0], kv[1]);

        assertThat(login.verify(params, RETURN_TO)).isEqualTo(Optional.empty());
    }

    @Test
    void sinCamposFirmadosSeRechaza() {
        steam.expect(never(), requestTo(ENDPOINT));
        Map<String, String> params = valid();
        params.remove("openid.signed");

        assertThat(login.verify(params, RETURN_TO)).isEmpty();
    }
}
