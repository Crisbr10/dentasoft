package app.dentasoft.shared.web;

import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.shared.DentasoftUrls;
import app.dentasoft.shared.Quotas;
import app.dentasoft.shared.RequestBodyLimit;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Web configuration shared by every module: OpenAPI, CORS and the cross-cutting filters, in this order: request ID,
 * Spring Boot's HTTP observation (metrics), uncaught exceptions, security headers, CORS, request size, (Spring Security
 * from M02-T02), rate limit.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CorsProperties.class, HttpProperties.class, RateLimitProperties.class})
class WebConfiguration {

    static final List<String> CORS_PATHS = List.of("/api/**", "/actuator/health/**");

    /** The OpenAPI server URL is the public API URL of the current environment. */
    @Bean
    OpenAPI dentasoftOpenApi(DentasoftUrls urls) {
        return new OpenAPI()
                .info(new Info().title("Dentasoft API").version("v1"))
                .servers(List.of(new Server().url(urls.api())));
    }

    /**
     * Browser access from {@code dentasoft.cors.allowed-origins} only, the exact origins of the variable. No
     * credentials: the API uses Bearer tokens, never cookies. Only the methods and headers the API uses, by name and never
     * with a wildcard: the active clinic's {@link ApiSecurity#CLINIC_HEADER}, an upload's {@link
     * ApiSecurity#FILE_NAME_HEADER} and a new appointment's {@link ApiSecurity#IDEMPOTENCY_KEY_HEADER} among them; {@code PATCH} or {@code DELETE} join with the first
     * endpoint that needs them. The {@code CorsFilter} runs before Spring Security, so preflights need no token and a
     * 401 still carries the headers the browser needs to read it.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT"));
        cors.setAllowedHeaders(List.of(
                HttpHeaders.AUTHORIZATION,
                HttpHeaders.CONTENT_TYPE,
                RequestIdFilter.HEADER,
                ApiSecurity.CLINIC_HEADER,
                ApiSecurity.FILE_NAME_HEADER,
                ApiSecurity.IDEMPOTENCY_KEY_HEADER));
        cors.setExposedHeaders(
                List.of(RequestIdFilter.HEADER, HttpHeaders.RETRY_AFTER, ApiSecurity.IDEMPOTENT_REPLAYED_HEADER));
        cors.setAllowCredentials(false);
        cors.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        CORS_PATHS.forEach(path -> source.registerCorsConfiguration(path, cors));
        return source;
    }

    @Bean
    FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        return registration(new RequestIdFilter(), Ordered.HIGHEST_PRECEDENCE);
    }

    /**
     * Inside the request ID, which its log line keeps, and the observation Spring Boot registers at {@code
     * HIGHEST_PRECEDENCE + 1}, which records the failure; around every other filter.
     */
    @Bean
    FilterRegistrationBean<UncaughtExceptionFilter> uncaughtExceptionFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        return registration(new UncaughtExceptionFilter(exceptionResolver), Ordered.HIGHEST_PRECEDENCE + 2);
    }

    @Bean
    FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter() {
        return registration(new SecurityHeadersFilter(), Ordered.HIGHEST_PRECEDENCE + 3);
    }

    @Bean
    FilterRegistrationBean<CorsFilter> corsFilter(CorsConfigurationSource corsConfigurationSource) {
        return registration(new CorsFilter(corsConfigurationSource), Ordered.HIGHEST_PRECEDENCE + 4);
    }

    @Bean
    FilterRegistrationBean<RequestSizeFilter> requestSizeFilter(
            HttpProperties properties,
            ObjectProvider<RequestBodyLimit> limits,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        return registration(
                new RequestSizeFilter(
                        properties.maxRequestBodySize().toBytes(),
                        limits.orderedStream().toList(),
                        exceptionResolver),
                Ordered.HIGHEST_PRECEDENCE + 5);
    }

    @Bean
    ClientIpResolver clientIpResolver(HttpProperties properties) {
        return new ClientIpResolver(properties.trustedProxies());
    }

    private static <T extends jakarta.servlet.Filter> FilterRegistrationBean<T> registration(T filter, int order) {
        FilterRegistrationBean<T> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(order);
        return registration;
    }

    /**
     * With the rate limits off ({@code DENTASOFT_RATE_LIMIT_ENABLED=false}, only for troubleshooting) the quotas are
     * off too: they share the limits' buckets and key. A warning at startup says so.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBooleanProperty(name = "dentasoft.rate-limit.enabled", havingValue = false)
    static class NoQuotasConfiguration {

        private static final Logger log = LoggerFactory.getLogger(NoQuotasConfiguration.class);

        @Bean
        Quotas quotas() {
            log.warn("Rate limits are off, and so are the quotas (invitations per clinic)");
            return (name, key, limit, period) -> Quotas.Decision.allow();
        }
    }

    /** Only built while the limit is on, so {@code DENTASOFT_RATE_LIMIT_ENABLED=false} needs no key or Redis. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBooleanProperty(name = "dentasoft.rate-limit.enabled", matchIfMissing = true)
    static class RateLimitConfiguration {

        @Bean
        RedisBuckets redisBuckets(LettuceConnectionFactory connectionFactory) {
            return new RedisBuckets(connectionFactory);
        }

        @Bean
        RateLimiter rateLimiter(RateLimitProperties properties, RedisBuckets redisBuckets, MeterRegistry registry) {
            return new RateLimiter(properties, redisBuckets, registry, InstantSource.system());
        }

        /** The quotas of the application (invitations per clinic…), on the same buckets as the request limits. */
        @Bean
        Quotas quotas(RateLimiter rateLimiter, MeterRegistry registry) {
            return new RedisQuotas(rateLimiter, registry);
        }

        /** The anonymous limit of the client IP, before Spring Security: also counts the requests it rejects. */
        @Bean
        FilterRegistrationBean<RateLimitFilter> clientIpRateLimitFilter(
                RateLimitProperties properties,
                RateLimiter rateLimiter,
                ClientIpResolver clientIpResolver,
                @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
            return registration(
                    new RateLimitFilter(
                            RateLimitFilter.Stage.CLIENT_IP,
                            rateLimiter,
                            clientIpResolver,
                            exceptionResolver,
                            properties),
                    RateLimitFilter.CLIENT_IP_ORDER);
        }

        /** The limit of each user, after Spring Security, once the user is known. */
        @Bean
        FilterRegistrationBean<RateLimitFilter> userRateLimitFilter(
                RateLimitProperties properties,
                RateLimiter rateLimiter,
                ClientIpResolver clientIpResolver,
                @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
            return registration(
                    new RateLimitFilter(
                            RateLimitFilter.Stage.USER, rateLimiter, clientIpResolver, exceptionResolver, properties),
                    RateLimitFilter.USER_ORDER);
        }
    }
}
