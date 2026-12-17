package com.metro.stockmon.controller;

import com.metro.stockmon.config.InformixConnectionManager;
import com.metro.stockmon.model.UserRole;
import com.metro.stockmon.model.UserStockState;
import com.metro.stockmon.service.AnalyticsService;
import com.metro.stockmon.service.AuthService.UserSession;
import com.metro.stockmon.service.CacheService;
import com.metro.stockmon.service.CostFilter;
import com.metro.stockmon.service.StockDataService;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

@RestController
@RequestMapping("/api")
public class DashboardController {

    private final AuthController authController;
    private final CacheService cacheService;
    private final StockDataService stockDataService;
    private final AnalyticsService analyticsService;
    private final InformixConnectionManager connMgr;

    @Value("${app.category:COSMETIC}")
    private String category;

    public DashboardController(AuthController authController, CacheService cacheService,
                               StockDataService stockDataService, AnalyticsService analyticsService,
                               InformixConnectionManager connMgr) {
        this.authController = authController;
        this.cacheService = cacheService;
        this.stockDataService = stockDataService;
        this.analyticsService = analyticsService;
        this.connMgr = connMgr;
    }

    private ResponseEntity<Map<String, Object>> unauth() {
        return ResponseEntity.status(401).body(Map.of("error", "Unauthorized", "auth", true));
    }

    @GetMapping("/status")
    public ResponseEntity<?> status(HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();
        UserStockState st = cacheService.getState(sess.username);
        return ResponseEntity.ok(Map.of(
                "busy", st.busy,
                "msg", st.msg,
                "meta", st.meta,
                "has_data", st.hasData(),
                "category", category,
                "username", sess.username,
                "role", sess.role.name()
        ));
    }

    @GetMapping("/data")
    public ResponseEntity<?> data(@RequestParam Map<String, String> params, HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();
        UserStockState st = cacheService.getState(sess.username);
        if (!st.hasData()) {
            return ResponseEntity.status(404).body(Map.of("error", "Belum ada data. Klik Refresh dari Informix atau Import Excel."));
        }
        try {
            return ResponseEntity.ok(forRole(sess, analyticsService.buildDashboard(st, params)));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    @GetMapping("/windrill")
    public ResponseEntity<?> windrill(@RequestParam Map<String, String> params, HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();
        UserStockState st = cacheService.getState(sess.username);
        if (!st.hasData()) {
            return ResponseEntity.status(404).body(Map.of("error", "Belum ada data."));
        }
        try {
            return ResponseEntity.ok(forRole(sess, analyticsService.buildWindrill(st, params)));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    @GetMapping("/mvdrill")
    public ResponseEntity<?> mvdrill(@RequestParam Map<String, String> params, HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();
        UserStockState st = cacheService.getState(sess.username);
        if (!st.hasData()) {
            return ResponseEntity.status(404).body(Map.of("error", "Belum ada data."));
        }
        try {
            return ResponseEntity.ok(forRole(sess, analyticsService.buildMvdrill(st, params)));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();

        String period = String.valueOf(body.getOrDefault("period", "")).trim();
        if (period.length() != 6 || !period.chars().allMatch(Character::isDigit)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Period harus YYYYMM, contoh 202611."));
        }
        int y = Integer.parseInt(period.substring(0, 4));
        int m = Integer.parseInt(period.substring(4, 6));
        LocalDate f0 = LocalDate.of(y, m, 1);
        LocalDate lastPlus2 = YearMonth.of(y, m).atEndOfMonth().plusDays(2);
        LocalDate today = LocalDate.now();
        LocalDate t0 = lastPlus2.isBefore(today) ? lastPlus2 : today;

        LocalDate dFrom = body.get("from") != null && !String.valueOf(body.get("from")).isBlank()
                ? LocalDate.parse(String.valueOf(body.get("from"))) : f0;
        LocalDate dTo = body.get("to") != null && !String.valueOf(body.get("to")).isBlank()
                ? LocalDate.parse(String.valueOf(body.get("to"))) : t0;
        LocalDate tomorrow = today.plusDays(1);
        if (dTo.isBefore(tomorrow)) dTo = tomorrow;

        int months = body.get("months") != null ? Math.max(1, Math.min(12, Integer.parseInt(String.valueOf(body.get("months"))))) : 3;

        try {
            stockDataService.refreshAsync(sess.username, period, dFrom, dTo, months);
            return ResponseEntity.ok(Map.of("ok", true, "period", period, "dt_from", dFrom.toString(), "dt_to", dTo.toString()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/import")
    public ResponseEntity<?> importExcel(@RequestParam("file") MultipartFile file, HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "File tidak ada."));
        }
        try {
            Map<String, Object> res = stockDataService.importExcel(sess.username, file.getInputStream(), file.getOriginalFilename());
            return ResponseEntity.ok(res);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    @GetMapping("/test-db")
    public ResponseEntity<?> testDb(HttpServletRequest req) {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return unauth();
        try {
            boolean ok = connMgr.testConnection();
            return ResponseEntity.ok(Map.of("ok", ok, "url", connMgr.buildJdbcUrl()));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("ok", false, "error", e.getMessage(), "url", connMgr.buildJdbcUrl()));
        }
    }

    @SuppressWarnings("unchecked")
    @GetMapping("/export/{name}")
    public ResponseEntity<byte[]> exportExcel(@PathVariable String name,
                                              @RequestParam Map<String, String> params,
                                              HttpServletRequest req) throws Exception {
        UserSession sess = authController.resolveSession(req);
        if (sess == null) return ResponseEntity.status(401).build();
        UserStockState st = cacheService.getState(sess.username);
        if (!st.hasData()) return ResponseEntity.status(404).build();

        Map<String, Object> d = analyticsService.buildDashboard(st, params);
        String period = String.valueOf(d.getOrDefault("period", "data"));
        boolean hideCost = sess.role == UserRole.Operation;

        List<Map<String, Object>> rows;
        switch (name) {
            case "brand" -> rows = (List<Map<String, Object>>) d.get("by_brand");
            case "store" -> rows = (List<Map<String, Object>>) d.get("by_store");
            case "neg" -> rows = (List<Map<String, Object>>) d.get("neg");
            case "dead" -> rows = (List<Map<String, Object>>) d.get("dead");
            case "win" -> {
                List<Map<String, Object>> wf = analyticsService.projectAllWinFull(st);
                Map<String, Object> win = (Map<String, Object>) d.get("win");
                rows = !wf.isEmpty() ? wf : (List<Map<String, Object>>) win.getOrDefault("detail", List.of());
            }
            case "repl" -> {
                Map<String, Object> repl = (Map<String, Object>) d.get("repl");
                rows = (List<Map<String, Object>>) repl.getOrDefault("detail", List.of());
            }
            case "replbrand" -> {
                Map<String, Object> repl = (Map<String, Object>) d.get("repl");
                rows = (List<Map<String, Object>>) repl.getOrDefault("by_brand", List.of());
            }
            case "agingbrand" -> {
                Map<String, Object> aging = (Map<String, Object>) d.get("aging");
                rows = (List<Map<String, Object>>) aging.getOrDefault("by_brand", List.of());
            }
            case "agingstore" -> {
                Map<String, Object> aging = (Map<String, Object>) d.get("aging");
                rows = (List<Map<String, Object>>) aging.getOrDefault("by_store", List.of());
            }
            case "lag" -> {
                Map<String, Object> lag = (Map<String, Object>) d.get("lag");
                rows = lag != null ? (List<Map<String, Object>>) lag.getOrDefault("top", List.of()) : List.of();
            }
            case "ltbrand" -> {
                Map<String, Object> lt = (Map<String, Object>) d.get("lt");
                rows = lt != null ? (List<Map<String, Object>>) lt.getOrDefault("by_brand", List.of()) : List.of();
            }
            case "ltstore" -> {
                Map<String, Object> lt = (Map<String, Object>) d.get("lt");
                rows = lt != null ? (List<Map<String, Object>>) lt.getOrDefault("by_store", List.of()) : List.of();
            }
            case "health" -> {
                Map<String, Object> health = (Map<String, Object>) d.get("health");
                rows = (List<Map<String, Object>>) health.getOrDefault("recon", List.of());
            }
            default -> {
                return ResponseEntity.notFound().build();
            }
        }

        if (rows == null) rows = List.of();

        List<String> cols = new ArrayList<>();
        if (!rows.isEmpty()) {
            for (String k : rows.get(0).keySet()) {
                if (k.startsWith("_")) continue;
                if (hideCost && CostFilter.isCostKey(k)) continue;
                cols.add(k);
            }
        }

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(name.toUpperCase());
            CellStyle headerStyle = wb.createCellStyle();
            Font hFont = wb.createFont();
            hFont.setBold(true);
            headerStyle.setFont(hFont);

            Row hRow = sheet.createRow(0);
            for (int c = 0; c < cols.size(); c++) {
                Cell cell = hRow.createCell(c);
                cell.setCellValue(cols.get(c));
                cell.setCellStyle(headerStyle);
            }

            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                Map<String, Object> item = rows.get(r);
                for (int c = 0; c < cols.size(); c++) {
                    Object v = item.get(cols.get(c));
                    if (v instanceof Number num) {
                        row.createCell(c).setCellValue(num.doubleValue());
                    } else if (v instanceof Boolean b) {
                        row.createCell(c).setCellValue(b);
                    } else if (v != null) {
                        row.createCell(c).setCellValue(v.toString());
                    }
                }
            }
            wb.write(out);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "_" + period + ".xlsx\"")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(out.toByteArray());
        }
    }

    /** Role Operation tidak boleh menerima nilai cost, termasuk lewat respons JSON. */
    private static Object forRole(UserSession sess, Map<String, Object> payload) {
        return sess.role == UserRole.Operation ? CostFilter.strip(payload) : payload;
    }
}
