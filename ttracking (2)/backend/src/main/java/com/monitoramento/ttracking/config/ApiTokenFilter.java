package com.monitoramento.ttracking.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Protecao opcional da API por token (configuravel via TTRACKING_API_TOKEN).
 * Quando o token nao esta definido a API fica aberta (uso em rede local).
 */
@Component
public class ApiTokenFilter extends OncePerRequestFilter {

    @Value("${ttracking.api.token:}")
    private String token;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (token == null || token.isBlank()) {
            return true;
        }
        String path = request.getRequestURI();
        return !path.startsWith("/api/")
                || path.equals("/api/health")
                || path.startsWith("/api/sites/")
                && path.endsWith("/stream");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {

        String provided = request.getHeader("X-TT-Token");
        if (provided == null) {
            provided = request.getParameter("token");
        }

        if (provided == null || !provided.equals(token)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"ok\":false,\"msg\":\"Token invalido ou ausente\"}");
            return;
        }

        chain.doFilter(request, response);
    }
}
