package com.metro.stockmon.service;

import com.metro.stockmon.model.UserStockState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class AnalyticsServiceTest {

    @Autowired
    private AnalyticsService analyticsService;

    @Autowired
    private CacheService cacheService;

    @Test
    @SuppressWarnings("unchecked")
    void testDashboardContractAndExistingCache() throws Exception {
        // 1. Test synthetic dataset covering all 8 tabs & KPIs
        UserStockState st = new UserStockState();
        Map<String, Object> mvRow = new LinkedHashMap<>();
        mvRow.put("ctg_no", "1");
        mvRow.put("ctg_name", "COSMETIC");
        mvRow.put("dept_no", "10");
        mvRow.put("dept_name", "COSMETICS");
        mvRow.put("dept_no2", "101");
        mvRow.put("dept_name3", "PARFUME");
        mvRow.put("class_no", "1001");
        mvRow.put("class_name", "LANCOME");
        mvRow.put("store_no", "10");
        mvRow.put("sku_no", "990011");
        mvRow.put("period", "202612");
        mvRow.put("sku_desc", "LANCOME TEST EDP");
        mvRow.put("style", "ST1");
        mvRow.put("unit_cost", "500000");
        mvRow.put("unit_rtl", "1000000");
        mvRow.put("bom", "10");
        mvRow.put("po", "5");
        mvRow.put("do", "0");
        mvRow.put("ist_in", "2");
        mvRow.put("ist_out", "1");
        mvRow.put("wrt_off", "0");
        mvRow.put("stk_adj", "0");
        mvRow.put("sales", "4");
        mvRow.put("eom_calc", "12");
        mvRow.put("lst_recd_date", "2026-12-02");
        mvRow.put("lst_md_date", null);

        Map<String, Object> dtRow = new LinkedHashMap<>();
        dtRow.put("ctg_name", "COSMETIC");
        dtRow.put("dept_name3", "PARFUME");
        dtRow.put("class_no", "1001");
        dtRow.put("class_name", "LANCOME");
        dtRow.put("period", "202612");
        dtRow.put("store_no", "10");
        dtRow.put("sku_no", "990011");
        dtRow.put("doc_no", "POS001");
        dtRow.put("doc_date", "2026-12-05");
        dtRow.put("update_dte", "2026-12-06");
        dtRow.put("qty", "4");
        dtRow.put("type", "09");
        dtRow.put("login_id", "informix");

        st.mv = List.of(mvRow);
        st.dt = List.of(dtRow);
        st.meta = new LinkedHashMap<>(Map.of("source", "Test", "period", "202612", "refreshed_at", "2026-12-16 17:00"));

        Map<String, Object> res = analyticsService.buildDashboard(st, Map.of());
        assertNotNull(res.get("kpi"));
        Map<String, Object> health = (Map<String, Object>) res.get("health");
        assertNotNull(health.get("recon"));
        assertEquals(6, ((List<?>) health.get("recon")).size());
        assertNotNull(res.get("aging"));
        assertNotNull(res.get("repl"));
        assertNotNull(res.get("win"));
        assertNotNull(res.get("by_brand"));
        assertNotNull(res.get("by_store"));

        // Drill-down Per Toko / Per Brand harus cocok dengan baris induknya
        for (Map<String, String> q : List.of(Map.of("d_store", "MPI"), Map.of("d_dept", "PARFUME", "d_brand", "LANCOME"))) {
            Map<String, Object> drill = analyticsService.buildMvdrill(st, q);
            for (String level : List.of("lvl", "rows")) {
                List<Map<String, Object>> rows = (List<Map<String, Object>>) drill.get(level);
                assertEquals(1, rows.size());
                assertEquals(12.0, rows.get(0).get("eom"));
                assertEquals(6_000_000.0, rows.get(0).get("eom_cost"));
            }
        }

        // 2. If user already has cached SQLite data in ./data, verify it builds cleanly too!
        Path dataDir = Path.of("./data");
        if (Files.isDirectory(dataDir)) {
            UserStockState adminSt = cacheService.getState("admin");
            if (adminSt.hasData()) {
                Map<String, Object> adminRes = analyticsService.buildDashboard(adminSt, Map.of());
                assertNotNull(((Map<String, Object>) adminRes.get("health")).get("recon"));
                assertNotNull(((Map<String, Object>) adminRes.get("kpi")).get("days"));
            }
        }
    }
}
