package ar.edu.utn.frc.tup.p4.usersservice.shared.notes;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Applies no-store before security and MVC, including every Notes error response. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class NotesCacheFilter extends OncePerRequestFilter {
    /** @param request incoming request
     * @param response private response
     * @param chain remaining filters
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if ("/api/users/notes".equals(path) || path.startsWith("/api/users/notes/")) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        }
        chain.doFilter(request, response);
    }
}
