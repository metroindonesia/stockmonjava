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

    public boolean hasData() {
        return mv != null && !mv.isEmpty();
    }
}
