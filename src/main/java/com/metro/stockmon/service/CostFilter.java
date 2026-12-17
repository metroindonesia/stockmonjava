package com.metro.stockmon.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Membuang nilai harga pokok (cost) dari payload API untuk role Operation.
 * Satu aturan dipakai bersama oleh endpoint JSON dan export Excel.
 */
public final class CostFilter {

    private CostFilter() {}

    /** Kolom/field yang memuat nilai cost. "cost_gt_rtl" hanya jumlah baris anomali, bukan nilai cost. */
    public static boolean isCostKey(String key) {
        String k = key.toLowerCase();
        if ("cost_gt_rtl".equals(k)) return false;
        return k.contains("cost") || k.startsWith("c_") || k.matches("ns\\d+");
    }

    /**
     * Salinan payload tanpa field cost; data asli (cache user) tidak diubah.
     * Persentase tanpa sales yang semula berbasis cost dihitung ulang berbasis qty,
     * supaya perbandingan cost antar barang tidak bisa diturunkan dari persentasenya.
     */
    public static Object strip(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String k = String.valueOf(e.getKey());
                if (!isCostKey(k)) out.put(k, strip(e.getValue()));
            }
            if (m.containsKey("old_cost") && m.containsKey("pct")) {
                out.put("pct", ratio(m.get("old_q"), m.get("eom_q")));
            }
            if (m.containsKey("w_cost") && m.containsKey("w_pct")) {
                out.put("w_pct", ratio(m.get("w_q"), m.get("eom")));
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object o : l) out.add(strip(o));
            return out;
        }
        return v;
    }

    private static Double ratio(Object part, Object total) {
        if (!(part instanceof Number p) || !(total instanceof Number t)) return null;
        return t.doubleValue() > 0 ? p.doubleValue() / t.doubleValue() : 0.0;
    }
}
