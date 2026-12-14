package com.foremen.config.gdrive;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.foremen.service.gdriveimport.GdriveImportLockGuard;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04b (Requirement 3.3) — the HTTP side of the whole-project import lock. Every mutating request
 * addressed to a project ({@code /api/projects/{id}/...}, {@code /api/<area>/project/{id}/...} or a
 * {@code projectId} query parameter) is refused with {@code 409 error.gdriveImport.locked} while the
 * project has a non-terminal import job. Reads and the import's own endpoints
 * ({@code .../import/gdrive/...}, which carry the cancel action) pass. Writes that name a child entity
 * only (for example {@code /api/rooms/{id}}) are covered by the service-level guard in
 * {@link com.foremen.service.estimateai.AiProjectLockGuard}.
 */
@Component
@RequiredArgsConstructor
public class GdriveImportLockInterceptor implements HandlerInterceptor {

    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Pattern PROJECT_IN_PATH = Pattern.compile("^/api/(?:.*?/)?projects?/(\\d+)(?:/.*)?$");

    private final GdriveImportLockGuard guard;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!WRITE_METHODS.contains(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        if (path == null || path.contains("/import/gdrive")) {
            return true;
        }
        Long projectId = projectId(path, request.getParameter("projectId"));
        if (projectId != null) {
            guard.assertUnlocked(projectId);
        }
        return true;
    }

    static Long projectId(String path, String param) {
        Matcher m = PROJECT_IN_PATH.matcher(path);
        if (m.matches()) {
            return parse(m.group(1));
        }
        return parse(param);
    }

    private static Long parse(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
