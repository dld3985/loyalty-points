package com.loyaltypoints.api.http;

import com.loyaltypoints.api.ApiRoutes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Puts the {@link CustomerRef} of the customer a route addresses into the logging context,
 * before access control or any work, so every line the request produces carries it:
 * a refusal, an access denial and a failure as much as a success.
 * {@link CorrelationFilter} clears it when the request ends.
 *
 * <p>Exists only in a process that answers requests. The one-shot jobs answer none, so they
 * are not given the key and are not asked for it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class RequestLogConfig implements WebMvcConfigurer {

    private final CustomerRef customerRef;

    public RequestLogConfig(@Value("${" + CustomerRef.KEY_PROPERTY + "}") String customerRefKey) {
        this.customerRef = new CustomerRef(customerRefKey);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
                    @Override
                    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)
                                        instanceof Map<?, ?> variables
                                && variables.get(ApiRoutes.CUSTOMER_ID_VARIABLE) != null) {
                            MDC.put(
                                    CustomerRef.MDC_KEY,
                                    customerRef.of(variables
                                            .get(ApiRoutes.CUSTOMER_ID_VARIABLE)
                                            .toString()));
                        }
                        return true;
                    }
                })
                .addPathPatterns(ApiRoutes.EVERYTHING)
                .order(Ordered.HIGHEST_PRECEDENCE);
    }
}
