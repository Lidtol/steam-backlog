package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.auth.SteamLogin;
import io.github.lidtol.steambacklog.dto.MeResponse;
import io.github.lidtol.steambacklog.service.PrivacyService;
import io.github.lidtol.steambacklog.steam.SteamSource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Inicio de sesión con Steam (OpenID 2.0). El cierre de sesión ({@code POST /api/auth/logout}) lo hace Spring
 * Security (ver {@code SecurityConfig}).
 * <ol>
 *   <li>{@code GET /api/auth/login} guarda en la sesión un valor aleatorio ({@code state}) y redirige a Steam.</li>
 *   <li>Steam devuelve al usuario a {@code /api/auth/steam/callback?state=...} con su identidad firmada.</li>
 *   <li>Se comprueba que el {@code state} es el de esta sesión (así nadie puede colarte su propia sesión con un
 *       enlace) y que Steam confirma la firma. Entonces se guarda el SteamID en la sesión y se vuelve a la app.</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/auth")
@Tag(name = "Sesión", description = "Inicio de sesión con Steam. Abre /api/auth/login en el navegador, no desde Swagger.")
public class AuthController {

    static final String STATE = "openid.state";
    static final String NAME = "steam.name";
    static final String CALLBACK = "/api/auth/steam/callback";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SteamLogin login;
    private final SteamSource steam;
    private final PrivacyService privacy;
    private final SecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
    private final String publicUrl;

    AuthController(SteamLogin login, SteamSource steam, PrivacyService privacy,
                   @Value("${app.public-url:}") String publicUrl) {
        this.login = login;
        this.steam = steam;
        this.privacy = privacy;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    @GetMapping("/login")
    @Operation(summary = "Empieza el inicio de sesión", description = "Redirige a la página de Steam.")
    public ResponseEntity<Void> login(HttpServletRequest request) {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String state = HexFormat.of().formatHex(bytes);
        request.getSession(true).setAttribute(STATE, state);
        String base = baseUrl(request);
        return redirect(login.loginUrl(base, base + CALLBACK + "?state=" + state));
    }

    @GetMapping("/steam/callback")
    @Operation(summary = "Vuelta desde Steam", description = "Comprueba la respuesta de Steam y abre la sesión.")
    public ResponseEntity<Void> callback(@RequestParam Map<String, String> params,
                                         HttpServletRequest request, HttpServletResponse response) {
        String base = baseUrl(request);
        HttpSession session = request.getSession(false);
        String expected = session == null ? null : (String) session.getAttribute(STATE);
        String state = params.getOrDefault("state", "");
        if (expected == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
            return redirect(URI.create(base + "/?login=caducado"));
        }
        session.removeAttribute(STATE);
        var steamid = login.verify(params, base + CALLBACK + "?state=" + state);
        if (steamid.isEmpty()) return redirect(URI.create(base + "/?login=fallido"));

        // Nuevo identificador de sesión al iniciarla, para que no sirva uno que alguien conociera de antes.
        request.changeSessionId();
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                steamid.get(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        // desde ahora es un usuario y no un perfil de terceros: la limpieza diaria no lo borra
        privacy.recordLogin(steamid.get());
        steam.personaName(steamid.get()).ifPresent(name -> request.getSession().setAttribute(NAME, name));
        return redirect(URI.create(base + "/"));
    }

    @GetMapping("/me")
    @Operation(summary = "¿Quién ha iniciado sesión?", description = "steamid y name son null si nadie.")
    public MeResponse me(@Parameter(hidden = true) Authentication auth, HttpServletRequest request) {
        if (auth == null || auth instanceof AnonymousAuthenticationToken || !auth.isAuthenticated()) {
            return new MeResponse(null, null);
        }
        HttpSession session = request.getSession(false);
        Object name = session == null ? null : session.getAttribute(NAME);
        return new MeResponse(auth.getName(), name == null ? null : name.toString());
    }

    /**
     * Dirección pública de la app, a la que Steam tiene que volver. Por defecto, la de la petición (con el proxy
     * de Angular es http://localhost:4200, porque conserva la cabecera Host). Si la app está detrás de otro proxy,
     * se fija con PUBLIC_URL.
     */
    private String baseUrl(HttpServletRequest request) {
        if (!publicUrl.isEmpty()) return publicUrl;
        return ServletUriComponentsBuilder.fromContextPath(request).replaceQuery(null).build().toUriString();
    }

    private static ResponseEntity<Void> redirect(URI to) {
        return ResponseEntity.status(HttpStatus.FOUND).location(to).build();
    }
}
