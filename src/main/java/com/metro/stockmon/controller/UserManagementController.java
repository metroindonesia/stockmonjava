package com.metro.stockmon.controller;

import com.metro.stockmon.model.UserRole;
import com.metro.stockmon.service.AuthService;
import com.metro.stockmon.service.AuthService.UserSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserManagementController {

    private final AuthService authService;
    private final AuthController authController;

    public UserManagementController(AuthService authService, AuthController authController) {
        this.authService = authService;
        this.authController = authController;
    }

    private ResponseEntity<?> requireAdmin(HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return ResponseEntity.status(401).body(Map.of("error", "Harus login terlebih dahulu."));
        if (sess.role != UserRole.Admin) return ResponseEntity.status(403).body(Map.of("error", "Hanya Admin yang dapat mengelola user."));
        return null;
    }

    @GetMapping
    public ResponseEntity<?> list(HttpServletRequest req) {
        ResponseEntity<?> err = requireAdmin(req);
        if (err != null) return err;
        return ResponseEntity.ok(authService.listUsers());
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, String> body, HttpServletRequest req) {
        ResponseEntity<?> err = requireAdmin(req);
        if (err != null) return err;
        try {
            UserRole role = UserRole.fromString(body.getOrDefault("role", "Operation"));
            return ResponseEntity.ok(authService.createUser(body.get("username"), body.get("password"), role));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable long id, @RequestBody Map<String, Object> body, HttpServletRequest req) {
        ResponseEntity<?> err = requireAdmin(req);
        if (err != null) return err;
        try {
            UserRole role = body.containsKey("role") ? UserRole.fromString(String.valueOf(body.get("role"))) : null;
            Boolean active = body.containsKey("active") ? Boolean.valueOf(String.valueOf(body.get("active"))) : null;
            String pwd = body.containsKey("password") ? String.valueOf(body.get("password")) : null;
            authService.updateUser(id, role, active, pwd);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable long id, HttpServletRequest req) {
        ResponseEntity<?> err = requireAdmin(req);
        if (err != null) return err;
        UserSession sess = authController.resolveSession(req);
        try {
            authService.deleteUser(id, sess.username);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
