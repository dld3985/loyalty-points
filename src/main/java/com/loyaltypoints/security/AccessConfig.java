package com.loyaltypoints.security;

import com.loyaltypoints.api.ApiRoutes;
import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.security.AccessPolicy.AccessRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Routes every {@code /api} request through the {@link AccessPolicy} before the controller runs. */
@Configuration(proxyBeanMethods = false)
public class AccessConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(AccessConfig.class);

    private final AccessPolicy policy;

    /**
     * Uses the deployment's {@link AccessPolicy} bean if there is one. Otherwise permits
     * everything, loudly, and only while the authentication feature is off: with the feature
     * on and no policy supplied the application does not start. Two competing policies stop
     * it from starting too.
     */
    public AccessConfig(ObjectProvider<AccessPolicy> supplied, LoyaltyProperties properties) {
        // TODO(authentication): ship an AccessPolicy that verifies a credential and ties the
        // caller to the customer the route addresses. The seam is here and tested
        // (AccessPolicyIT); until a policy exists, loyalty.features.authentication stays off.
        this.policy = supplied.getIfAvailable(() -> {
            if (properties.features().authentication()) {
                throw new IllegalStateException(
                        "loyalty.features.authentication is on and no AccessPolicy bean is available");
            }
            log.warn("Authentication is DISABLED (loyalty.features.authentication=false): "
                    + "any caller can act for any customer. Local development only.");
            return request -> {};
        });
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
                    @Override
                    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                        String customerId = variables instanceof Map<?, ?> map
                                        && map.get(ApiRoutes.CUSTOMER_ID_VARIABLE) != null
                                ? map.get(ApiRoutes.CUSTOMER_ID_VARIABLE).toString()
                                : null;
                        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                        policy.check(new AccessRequest(
                                request.getMethod(),
                                route == null ? null : route.toString(),
                                customerId,
                                request::getHeader));
                        return true;
                    }
                })
                .addPathPatterns(ApiRoutes.EVERYTHING);
    }
}
