package pl.jollycart.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Ochrona przed CSRF (Cross-Site Request Forgery): odrzuca zadania zmieniajace dane
 * (POST, PUT, PATCH, DELETE na /api/**), ktore pochodza z obcego adresu.
 *
 * Wlaczamy ja zamiast standardowych tokenow CSRF Springa, bo nie wymaga zmian we frontendzie.
 * Szczegoly decyzji: zob. OriginPolicy.
 */
public class OriginCheckFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(OriginCheckFilter.class);

    private final List<String> allowedOrigins;

    public OriginCheckFilter(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !OriginPolicy.isChecked(request.getMethod(), request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String origin = request.getHeader("Origin");
        String referer = request.getHeader("Referer");

        if (OriginPolicy.isAllowed(origin, referer, sameOrigin(request), allowedOrigins)) {
            filterChain.doFilter(request, response);
            return;
        }

        log.warn("Zablokowano {} {} - żądanie z niedozwolonego źródła (Origin={})",
                request.getMethod(), request.getRequestURI(), abbreviate(origin != null ? origin : referer));

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"message\":\"Żądanie z niedozwolonego źródła\"}");
    }

    // Adres, pod ktorym serwer widzi samego siebie. Za serwerem posredniczacym (Azure)
    // schemat i host pochodza z naglowkow X-Forwarded-*, gdy wlaczono forward-headers-strategy.
    private String sameOrigin(HttpServletRequest request) {
        String scheme = request.getScheme();
        int port = request.getServerPort();

        boolean defaultPort = ("http".equals(scheme) && port == 80)
                || ("https".equals(scheme) && port == 443);

        return scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }

    private String abbreviate(String value) {
        if (value == null) {
            return "brak";
        }

        String clean = value.replaceAll("[\\p{Cntrl}]", " ");

        return clean.length() > 120 ? clean.substring(0, 120) + "..." : clean;
    }
}
