package com.metro.stockmon.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CostFilterTest {

    @Test
    void costKeysAreRecognised() {
        for (String k : List.of("unit_cost", "eom_cost", "cost", "cost_grp", "c_0-90", "ns1", "ns12")) {
            assertTrue(CostFilter.isCostKey(k), k);
        }
        for (String k : List.of("eom", "eom_rtl", "unit_rtl", "q_0-90", "class_name", "cost_gt_rtl")) {
            assertFalse(CostFilter.isCostKey(k), k);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void stripRemovesNestedCostAndKeepsSource() {
        Map<String, Object> row = Map.of("old_q", 2.0, "eom_q", 8.0, "old_cost", 900.0, "eom_cost", 1000.0, "pct", 0.9);
        Map<String, Object> src = Map.of("kpi", Map.of("eom", 8.0, "eom_cost", 1000.0), "rows", List.of(row));

        Map<String, Object> out = (Map<String, Object>) CostFilter.strip(src);

        assertFalse(out.toString().contains("cost"), out.toString());
        Map<String, Object> r = ((List<Map<String, Object>>) out.get("rows")).get(0);
        assertEquals(0.25, (Double) r.get("pct"), 1e-9);
        assertEquals(900.0, row.get("old_cost"));
    }
}
