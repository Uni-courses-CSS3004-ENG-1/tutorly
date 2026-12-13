package com.endev.tutoring.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;

// Every answer says which copy of the service sent it, e.g. "X-Instance: booking-service/3f2a1c9d0b7e".
// In Docker the host name is the container id, so two copies have two names: calling the same URL a few
// times through the gateway shows the load balancer taking turns.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class InstanceHeaderFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Instance";

    private final String instance;

    public InstanceHeaderFilter(Environment environment) {
        this.instance = environment.getProperty("spring.application.name", "app") + "/" + hostName();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HEADER, instance);
        chain.doFilter(request, response);
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "unknown";
        }
    }
}
