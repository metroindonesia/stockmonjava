package com.metro.stockmon.model;

import java.util.*;

public class UserStockState {
    public volatile boolean busy = false;
    public volatile String msg = "";
    public List<Map<String, Object>> mv = null;
    public List<Map<String, Object>> dt = null;
    public List<Map<String, Object>> lr = null;
    public List<Map<String, Object>> pol = null;
    public Map<String, Object> meta = new LinkedHashMap<>();

    // Cached window drill-down state per user
    public volatile String winKey = null;
    public volatile List<Map<String, Object>> winFullNos = null;
    public volatile List<Map<String, Object>> winFullAll = null;

    // Hasil hitung terakhir untuk drill-down Per Toko / Per Brand. Diganti utuh (satu referensi),
    // dan hanya dipakai bila key filter sama serta mvSource masih data yang sedang dimuat.
    public record DrillSnapshot(String key, List<Map<String, Object>> mvSource, List<Map<String, Object>> mv,
                                int days, List<Map<String, Object>> window) {}
    public volatile DrillSnapshot drill = null;

    public boolean hasData() {
        return mv != null && !mv.isEmpty();
    }
}
