package com.metro.stockmon.controller;

import com.metro.stockmon.service.AuthService;
import com.metro.stockmon.service.AuthService.UserSession;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/whoami")
    public ResponseEntity<?> whoami(HttpServletRequest req) {
        UserSession sess = resolveSession(req);
        if (sess == null) {
            return ResponseEntity.ok(Map.of("authenticated", false));
        }
        return ResponseEntity.ok(Map.of(
                "authenticated", true,
                "username", sess.username,
                "role", sess.role.name()
        ));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body, HttpServletResponse resp) {
        try {
            UserSession sess = authService.login(body.get("username"), body.get("password"));
            Cookie cookie = new Cookie(AuthService.SESSION_COOKIE, sess.token);
            cookie.setHttpOnly(true);
            cookie.setPath("/");
            resp.addCookie(cookie);
            return ResponseEntity.ok(Map.of(
                    "ok", true,
                    "username", sess.username,
                    "role", sess.role.name()
            ));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(429).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(401).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(HttpServletRequest req, HttpServletResponse resp) {
        String token = extractCookie(req);
        authService.logout(token);
        Cookie cookie = new Cookie(AuthService.SESSION_COOKIE, "");
        cookie.setMaxAge(0);
        cookie.setPath("/");
        resp.addCookie(cookie);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/change-password")
    public ResponseEntity<?> changePassword(@RequestBody Map<String, String> body, HttpServletRequest req) {
        UserSession sess = resolveSession(req);
        if (sess == null) return ResponseEntity.status(401).body(Map.of("error", "Harus login terlebih dahulu."));
        try {
            authService.changePassword(sess.username, body.get("oldPassword"), body.get("newPassword"));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    public UserSession resolveSession(HttpServletRequest req) {
        return authService.getSession(extractCookie(req));
    }

    private String extractCookie(HttpServletRequest req) {
        if (req.getCookies() == null) return null;
        for (Cookie c : req.getCookies()) {
            if (AuthService.SESSION_COOKIE.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }
}
