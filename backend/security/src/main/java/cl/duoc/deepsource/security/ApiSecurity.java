package cl.duoc.deepsource.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

@Configuration
public class ApiSecurity {
    private static final String CREATED_RESOURCE = "deepsource.audit.created-resource";

    public static void createdResource(HttpServletRequest request, String id) {
        request.setAttribute(CREATED_RESOURCE, id);
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http, IdentityVerifier verifier, AppAttestation attestation,
                            @Value("${spring.application.name}") String service,
                            @Value("${deepsource.rate-limit.address:1200}") int addressLimit,
                            @Value("${deepsource.rate-limit.read:360}") int readLimit,
                            @Value("${deepsource.rate-limit.write:90}") int writeLimit) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .headers(headers -> headers.addHeaderWriter(new StaticHeadersWriter("X-DeepSource-Service", service)))
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/v1/**").authenticated().anyRequest().denyAll())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, err) -> res.setStatus(401)))
                .addFilterBefore(new FirebaseFilter(verifier, attestation, addressLimit, readLimit, writeLimit),
                        AnonymousAuthenticationFilter.class)
                .build();
    }

    static final class FirebaseFilter extends OncePerRequestFilter {
        private static final org.slf4j.Logger AUDIT = LoggerFactory.getLogger("deepsource.security.audit");
        private static final long MAX_DECLARED_BODY_BYTES = 4L * 1024 * 1024;
        private static final int REJECTION_LOGS_PER_STATUS = 12;
        private final RequestQuota addresses = new RequestQuota(16384, System::nanoTime);
        private final RequestQuota users = new RequestQuota(16384, System::nanoTime);
        private final RequestQuota rejectionLogs = new RequestQuota(5, System::nanoTime);
        private final IdentityVerifier verifier;
        private final AppAttestation attestation;
        private final int addressLimit;
        private final int readLimit;
        private final int writeLimit;

        FirebaseFilter(IdentityVerifier verifier, AppAttestation attestation, int addressLimit, int readLimit, int writeLimit) {
            if (addressLimit < 1 || readLimit < 1 || writeLimit < 1) throw new IllegalArgumentException("Invalid quota");
            this.verifier = verifier;
            this.attestation = attestation;
            this.addressLimit = addressLimit;
            this.readLimit = readLimit;
            this.writeLimit = writeLimit;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (!addresses.allow(request.getRemoteAddr(), addressLimit)) {
                throttled(response);
                return;
            }
            Actor actor = null;
            AppAttestation.Result check = null;
            boolean read = request.getMethod().equals("GET") || request.getMethod().equals("HEAD");
            boolean failed = false;
            try {
                var headers = request.getHeaders("Authorization");
                String header = headers.hasMoreElements() ? headers.nextElement() : "";
                if (headers.hasMoreElements() || !header.startsWith("Bearer ") || header.length() <= 7 || header.length() > 8192) {
                    response.setStatus(401);
                    return;
                }
                if (request.getContentLengthLong() > MAX_DECLARED_BODY_BYTES) {
                    response.setStatus(413);
                    return;
                }
                try {
                    actor = verifier.verify(header.substring(7));
                } catch (IdentityVerifier.IdentityUnavailable exception) {
                    response.setStatus(503);
                    return;
                } catch (IdentityVerifier.InvalidIdentity exception) {
                    response.setStatus(exception.authenticated() ? 403 : 401);
                    return;
                }
                if (!users.allow((read ? "read:" : "write:") + actor.uid(), read ? readLimit : writeLimit)) {
                    throttled(response);
                    return;
                }
                check = attestation.inspect(request.getHeaders("X-Firebase-AppCheck"));
                if (attestation.denies(check)) {
                    response.setStatus(check == AppAttestation.Result.UNAVAILABLE ? 503 : 403);
                    return;
                }
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));
                SecurityContextHolder.setContext(context);
                chain.doFilter(request, response);
            } catch (IOException | ServletException | RuntimeException error) {
                failed = true;
                throw error;
            } finally {
                int status = failed ? 500 : response.getStatus();
                if (status == 429 || (actor == null && status >= 400 && !failed)) {
                    if (rejectionLogs.allow(Integer.toString(status), REJECTION_LOGS_PER_STATUS)) {
                        AUDIT.info("stage=request_rejected status={}", status);
                    }
                } else if (!read || status >= 400 || (check != null && check != AppAttestation.Result.LOCAL)) {
                    audit(request, actor, check, status);
                }
            }
        }

        private static void throttled(HttpServletResponse response) {
            response.setHeader("Retry-After", "60");
            response.setStatus(429);
        }

        private static void audit(HttpServletRequest request, Actor actor, AppAttestation.Result check, int status) {
            Object attrs = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            Map<?, ?> variables = attrs instanceof Map<?, ?> map ? map : Map.of();
            String method = request.getMethod();
            AUDIT.info("method={} route={} actor={} project={} resource={} target={} status={} app_check={}",
                    method.matches("GET|HEAD|POST|PUT|PATCH|DELETE|OPTIONS") ? method : "OTHER",
                    request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE),
                    safe(actor == null ? null : actor.uid()),
                    safe(variables.get("projectId")),
                    safe(variables.getOrDefault("entryId", null) != null ? variables.get("entryId")
                            : variables.containsKey("id") ? variables.get("id") : request.getAttribute(CREATED_RESOURCE)),
                    safe(variables.get("uid")), status, check);
        }

        private static String safe(Object value) {
            return value instanceof String id && id.matches("[a-zA-Z0-9_-]{1,128}") ? id : "-";
        }
    }
}
