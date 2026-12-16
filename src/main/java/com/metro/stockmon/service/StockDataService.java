package com.metro.stockmon.service;

import com.metro.stockmon.config.InformixConnectionManager;
import com.metro.stockmon.model.UserStockState;
import org.apache.poi.ss.usermodel.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class StockDataService {

    private static final String EXCL_STORES = "('C2','69','FD','30','31','32','33')";
    private static final List<String> LOCK_CODES = List.of("-245", "-107", "-144", "-154", "-243", "-244");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final List<String> MV_COLS = List.of(
            "ctg_no", "ctg_name", "dept_no", "dept_name", "dept_no2", "dept_name3", "class_name", "store_no", "sku_no",
            "period", "class_no", "sku_desc", "style", "unit_cost", "unit_rtl", "bom", "po", "do", "ist_in", "ist_out",
            "wrt_off", "stk_adj", "sales", "eom_calc", "lst_recd_date", "lst_md_date"
    );

    private static final List<String> DT_COLS = List.of(
            "ctg_no", "ctg_name", "dept_no", "dept_name", "dept_no2", "dept_name3", "class_no", "class_name", "period",
            "store_no", "sku_no", "sku_desc", "style", "unit_cost", "unit_rtl", "unit_rtl4", "doc_no", "doc_date", "qty",
            "type", "update_dte", "login_id"
    );

    private final InformixConnectionManager connMgr;
    private final CacheService cacheService;

    @Value("${app.category:COSMETIC}")
    private String category;

    @Value("${app.lastrecv-months:24}")
    private int lastrecvMonths;

    @Value("${app.leadtime-months:6}")
    private int leadtimeMonths;

    public StockDataService(InformixConnectionManager connMgr, CacheService cacheService) {
        this.connMgr = connMgr;
        this.cacheService = cacheService;
    }

    public void refreshAsync(String username, String period, LocalDate dFrom, LocalDate dTo, int months) {
        UserStockState st = cacheService.getState(username);
        if (st.busy) throw new IllegalStateException("Refresh sedang berjalan.");
        st.busy = true;
        st.msg = "Menghubungkan ke Informix JDBC...";

        Thread.ofVirtual().start(() -> {
            try {
                try {
                    fetchAll(st, period, dFrom, dTo, months);
                } catch (Exception e) {
                    if (isLockError(e)) {
                        st.msg = "Tabel sedang dikunci proses lain, mencoba ulang dalam 20 detik...";
                        Thread.sleep(20_000);
                        fetchAll(st, period, dFrom, dTo, months);
                    } else {
                        throw e;
                    }
                }
                cacheService.saveCache(username, st);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (isLockError(e)) {
                    msg += " | Kemungkinan tabel sedang dikunci/di-update proses lain (batch). Data lama tetap dipakai; coba Refresh lagi beberapa menit lagi.";
                }
                st.msg = "GAGAL: " + msg;
            } finally {
                st.busy = false;
            }
        });
    }

    private boolean isLockError(Throwable t) {
        String s = t.getMessage() == null ? "" : t.getMessage();
        return LOCK_CODES.stream().anyMatch(s::contains);
    }

    private void fetchAll(UserStockState st, String period, LocalDate dFrom, LocalDate dTo, int months) throws SQLException {
        String pStart = periodAdd(period, -(months - 1));
        LocalDate lrCutoff = LocalDate.now().minusDays(Math.round(lastrecvMonths * 30.5));
        LocalDate polTo = LocalDate.now();
        LocalDate polFrom = polTo.minusDays(Math.round(leadtimeMonths * 30.5));

        List<String> warn = new ArrayList<>();
        List<Map<String, Object>> mv;
        List<Map<String, Object>> dt;
        List<Map<String, Object>> lr = null;
        List<Map<String, Object>> pol = null;

        try (Connection con = connMgr.getConnection()) {
            st.msg = "Menarik Movement " + pStart + " s/d " + period + "...";
            mv = queryByCols(con, sqlMovement(), MV_COLS, pStart, period);
            cleanMv(mv);

            boolean hasPeriod = mv.stream().anyMatch(r -> period.equals(str(r.get("period"))));
            if (!hasPeriod) {
                throw new RuntimeException("Movement periode " + period + " kosong.");
            }

            st.msg = "Menarik Doc Trx " + dFrom + " s/d " + dTo + "...";
            dt = queryByCols(con, sqlDocTrx(), DT_COLS, java.sql.Date.valueOf(dFrom), java.sql.Date.valueOf(dTo));
            cleanDt(dt);

            try {
                st.msg = "Menarik histori penerimaan sejak " + lrCutoff + " (untuk aging)... bisa beberapa menit";
                lr = queryByCols(con, sqlLastRecv(), List.of("store_no", "sku_no", "type", "last_dt", "first_dt"),
                        java.sql.Date.valueOf(lrCutoff));
                cleanLr(lr);
            } catch (Exception e) {
                warn.add("aging: " + truncate(e.getMessage(), 150));
            }

            try {
                st.msg = "Menarik histori PO " + polFrom + " s/d " + polTo + " (untuk lead time)...";
                pol = queryByCols(con, sqlPoLt(), List.of("doc_no", "store_no", "class_no", "doc_date", "post_date", "qty"),
                        java.sql.Date.valueOf(polFrom), java.sql.Date.valueOf(polTo));
                cleanPol(pol);
            } catch (Exception e) {
                warn.add("lead time: " + truncate(e.getMessage(), 150));
            }
        }

        applyData(st, mv, dt, lr, pol, "Informix JDBC", Map.of(
                "dt_req_from", dFrom.toString(),
                "dt_req_to", dTo.toString()
        ));

        st.msg = String.format("Selesai: %,d baris Movement, %,d baris Doc Trx%s%s%s",
                st.mv.size(), st.dt.size(),
                lr != null ? String.format(", %,d histori terima", lr.size()) : "",
                pol != null ? String.format(", %,d dok PO.", pol.size()) : ".",
                warn.isEmpty() ? "" : (" PERINGATAN: " + String.join("; ", warn)));
    }

    public Map<String, Object> importExcel(String username, InputStream in, String filename) throws Exception {
        UserStockState st = cacheService.getState(username);
        List<Map<String, Object>> mv = new ArrayList<>();
        List<Map<String, Object>> dt = new ArrayList<>();

        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sMv = wb.getSheet("Movement");
            Sheet sDt = wb.getSheet("Doc Trx");
            if (sMv == null || sDt == null) {
                throw new IllegalArgumentException("File Excel harus memiliki sheet 'Movement' dan 'Doc Trx'.");
            }
            DataFormatter fmt = new DataFormatter();

            for (int r = 1; r <= sMv.getLastRowNum(); r++) {
                Row row = sMv.getRow(r);
                if (row == null) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                for (int c = 0; c < 24; c++) {
                    m.put(MV_COLS.get(c), readCell(row.getCell(c), fmt));
                }
                m.put("lst_recd_date", null);
                m.put("lst_md_date", null);
                if (!str(m.get("sku_no")).isEmpty() && !str(m.get("store_no")).isEmpty()) {
                    mv.add(m);
                }
            }

            Row dtHeader = sDt.getRow(0);
            int dtColCount = dtHeader != null ? dtHeader.getLastCellNum() : DT_COLS.size();
            boolean hasExtraFormulaCol = dtColCount >= DT_COLS.size() + 1;

            for (int r = 1; r <= sDt.getLastRowNum(); r++) {
                Row row = sDt.getRow(r);
                if (row == null) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                int srcCol = 0;
                for (int c = 0; c < DT_COLS.size(); c++) {
                    if (hasExtraFormulaCol && srcCol == 20) srcCol++; // skip type_desc formula col
                    m.put(DT_COLS.get(c), readCell(row.getCell(srcCol), fmt));
                    srcCol++;
                }
                if (!str(m.get("sku_no")).isEmpty()) {
                    dt.add(m);
                }
            }
        }

        cleanMv(mv);
        cleanDt(dt);
        applyData(st, mv, dt, null, null, "Excel: " + filename, Map.of());
        cacheService.saveCache(username, st);
        st.msg = String.format("Import OK: %,d baris Movement, %,d baris Doc Trx.", st.mv.size(), st.dt.size());
        return Map.of("ok", true, "mv_rows", st.mv.size(), "dt_rows", st.dt.size());
    }

    private String readCell(Cell cell, DataFormatter fmt) {
        if (cell == null) return "";
        CellType t = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (t == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.getDateCellValue().toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toString();
        }
        if (t == CellType.NUMERIC) {
            double d = cell.getNumericCellValue();
            if (d == Math.rint(d)) return String.valueOf((long) d);
            return String.valueOf(d);
        }
        return fmt.formatCellValue(cell).trim();
    }

    private void applyData(UserStockState st,
                           List<Map<String, Object>> mvRaw,
                           List<Map<String, Object>> dtRaw,
                           List<Map<String, Object>> lr,
                           List<Map<String, Object>> pol,
                           String source,
                           Map<String, String> extra) {
        List<Map<String, Object>> mv = mvRaw.stream()
                .filter(r -> category.equalsIgnoreCase(str(r.get("ctg_name"))))
                .toList();
        List<Map<String, Object>> dt = dtRaw.stream()
                .filter(r -> category.equalsIgnoreCase(str(r.get("ctg_name"))))
                .toList();
        if (mv.isEmpty()) {
            throw new RuntimeException("Tidak ada data kategori " + category + ".");
        }

        TreeSet<String> periods = new TreeSet<>();
        for (Map<String, Object> r : mv) {
            String p = str(r.get("period"));
            if (!p.isEmpty()) periods.add(p);
        }

        String dtFrom = "";
        String dtTo = "";
        for (Map<String, Object> r : dt) {
            String u = normDate(r.get("update_dte"));
            if (u != null) {
                if (dtFrom.isEmpty() || u.compareTo(dtFrom) < 0) dtFrom = u;
                if (dtTo.isEmpty() || u.compareTo(dtTo) > 0) dtTo = u;
            }
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("source", source);
        meta.put("refreshed_at", LocalDateTime.now().format(TS_FMT));
        meta.put("refreshed", meta.get("refreshed_at"));
        meta.put("period", periods.isEmpty() ? "" : periods.last());
        meta.put("periods", String.join(",", periods));
        meta.put("mv_rows", mv.size());
        meta.put("dt_rows", dt.size());
        meta.put("dt_from", dtFrom);
        meta.put("dt_to", dtTo);
        meta.putAll(extra);

        if (lr != null && !lr.isEmpty()) {
            String lrMin = null;
            for (Map<String, Object> r : lr) {
                String fd = normDate(r.get("first_dt"));
                if (fd != null && (lrMin == null || fd.compareTo(lrMin) < 0)) lrMin = fd;
            }
            if (lrMin != null) meta.put("lr_from", lrMin);
        }
        if (pol != null && !pol.isEmpty()) {
            String pMin = null, pMax = null;
            for (Map<String, Object> r : pol) {
                String pd = normDate(r.get("post_date"));
                if (pd != null) {
                    if (pMin == null || pd.compareTo(pMin) < 0) pMin = pd;
                    if (pMax == null || pd.compareTo(pMax) > 0) pMax = pd;
                }
            }
            if (pMin != null) meta.put("pol_from", pMin);
            if (pMax != null) meta.put("pol_to", pMax);
        }

        st.mv = mv;
        st.dt = dt;
        st.lr = lr;
        st.pol = pol;
        st.meta = meta;
        st.winKey = null;
        st.winFullNos = null;
        st.winFullAll = null;
    }

    private void cleanMv(List<Map<String, Object>> mv) {
        for (Map<String, Object> r : mv) {
            r.put("lst_recd_date", normDate(r.get("lst_recd_date")));
            r.put("lst_md_date", normDate(r.get("lst_md_date")));
        }
    }

    private void cleanDt(List<Map<String, Object>> dt) {
        for (Map<String, Object> r : dt) {
            r.put("type", zfill2(str(r.get("type"))));
            r.put("doc_date", normDate(r.get("doc_date")));
            r.put("update_dte", normDate(r.get("update_dte")));
        }
    }

    private void cleanLr(List<Map<String, Object>> lr) {
        for (Map<String, Object> r : lr) {
            r.put("type", zfill2(str(r.get("type"))));
            r.put("last_dt", normDate(r.get("last_dt")));
            r.put("first_dt", normDate(r.get("first_dt")));
        }
    }

    private void cleanPol(List<Map<String, Object>> pol) {
        for (Map<String, Object> r : pol) {
            r.put("doc_date", normDate(r.get("doc_date")));
            r.put("post_date", normDate(r.get("post_date")));
        }
    }

    private static String zfill2(String s) {
        if (s.isEmpty()) return "";
        return s.length() == 1 ? ("0" + s) : s;
    }

    public static String normDate(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        if (s.length() >= 10 && s.charAt(4) == '-' && s.charAt(7) == '-') {
            String d = s.substring(0, 10);
            if (d.startsWith("1900") || d.startsWith("0001")) return null;
            return d;
        }
        return null;
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private List<Map<String, Object>> queryByCols(Connection con, String sql, List<String> colNames, Object... params) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                int cols = Math.min(md.getColumnCount(), colNames.size());
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= cols; i++) {
                        Object val = rs.getObject(i);
                        row.put(colNames.get(i - 1), val == null ? null : val.toString().trim());
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    public static String periodAdd(String period, int deltaMonths) {
        int y = Integer.parseInt(period.substring(0, 4));
        int m = Integer.parseInt(period.substring(4, 6));
        int total = y * 12 + (m - 1) + deltaMonths;
        int ny = Math.floorDiv(total, 12);
        int nm = Math.floorMod(total, 12) + 1;
        return String.format("%04d%02d", ny, nm);
    }

    private String sqlMovement() {
        return """
            SELECT f.ctg_no, f.ctg_name, e.dept_no, e.dept_name, d.dept_no, d.dept_name, c.class_name, a.store_no, a.sku_no,
                   a.period, a.class_no, a.sku_desc, a.style, b.unit_cost, a.unit_rtl, a.bom, a.po, a.do, a.ist_in, a.ist_out,
                   a.wrt_off, a.stk_adj, a.sales,
                   SUM(a.bom+a.po-a.do+a.ist_in-a.ist_out-a.wrt_off+a.stk_adj-a.sales) AS eom_calc,
                   a.lst_recd_date, a.lst_md_date
            FROM ptmrm.dm_skuol a, ptmrm.sku b, ptmrm.class c, ptmrm.dept d, ptmrm.hrd_dept e, ptmrm.mcd_ctg f, sku_st g
            WHERE a.sku_no = b.sku_no AND b.class_no = c.class_no AND c.dept_no = d.dept_no AND d.hrd_dept = e.dept_no
              AND e.mcd_ctg = f.ctg_no AND ((a.period BETWEEN ? AND ?)) AND a.sku_no = g.sku_no AND a.store_no = g.store_no
              AND c.class_no < '9000' AND a.store_no NOT IN %s
              AND f.ctg_name = '%s'
            GROUP BY f.ctg_no, f.ctg_name, e.dept_no, e.dept_name, d.dept_no, d.dept_name, c.class_name, a.store_no, a.sku_no,
                     a.period, a.class_no, a.sku_desc, a.style, b.unit_cost, a.unit_rtl, a.bom, a.po, a.do, a.ist_in, a.ist_out,
                     a.wrt_off, a.stk_adj, a.sales, a.lst_recd_date, a.lst_po_no, a.lst_qty_recd, a.lst_md_date, a.mark_on, a.eom, soh
            ORDER BY f.ctg_no, e.dept_no, d.dept_no, a.class_no, a.sku_no, a.period
            """.formatted(EXCL_STORES, category);
    }

    private String sqlDocTrx() {
        return """
            SELECT f.ctg_no, f.ctg_name, e.dept_no, e.dept_name, d.dept_no, d.dept_name, b.class_no, c.class_name, a.period,
                   a.store_no, a.sku_no, b.sku_desc, b.style, b.unit_cost, b.unit_rtl, a.unit_rtl, a.doc_no, a.doc_date, a.qty,
                   a.type, a.update_dte, a.login_id
            FROM ptmrm.sku_mv a, ptmrm.sku b, ptmrm.class c, ptmrm.dept d, ptmrm.hrd_dept e, ptmrm.mcd_ctg f
            WHERE a.sku_no = b.sku_no AND b.class_no = c.class_no AND c.dept_no = d.dept_no AND d.hrd_dept = e.dept_no
              AND e.mcd_ctg = f.ctg_no AND f.ctg_name = '%s'
              AND ((a.update_dte BETWEEN ? AND ?) AND (c.class_no < '9000')
              AND (a.store_no NOT IN %s))
            ORDER BY f.ctg_no, e.dept_no, d.dept_no, b.class_no, a.sku_no, a.doc_date
            """.formatted(category, EXCL_STORES);
    }

    private String sqlLastRecv() {
        return """
            SELECT a.store_no, a.sku_no, a.type, MAX(a.update_dte) AS last_dt, MIN(a.update_dte) AS first_dt
            FROM ptmrm.sku_mv a, ptmrm.sku b, ptmrm.class c, ptmrm.dept d, ptmrm.hrd_dept e, ptmrm.mcd_ctg f
            WHERE a.sku_no = b.sku_no AND b.class_no = c.class_no AND c.class_no < '9000'
              AND c.dept_no = d.dept_no AND d.hrd_dept = e.dept_no AND e.mcd_ctg = f.ctg_no AND f.ctg_name = '%s'
              AND a.type IN ('02','05','06') AND a.qty > 0 AND a.doc_date >= ?
              AND a.store_no NOT IN %s
            GROUP BY a.store_no, a.sku_no, a.type
            """.formatted(category, EXCL_STORES);
    }

    private String sqlPoLt() {
        return """
            SELECT a.doc_no, a.store_no, b.class_no, MIN(a.doc_date) AS doc_date, MAX(a.update_dte) AS post_date, SUM(a.qty) AS qty
            FROM ptmrm.sku_mv a, ptmrm.sku b, ptmrm.class c, ptmrm.dept d, ptmrm.hrd_dept e, ptmrm.mcd_ctg f
            WHERE a.sku_no = b.sku_no AND b.class_no = c.class_no AND c.class_no < '9000' AND a.type = '02'
              AND c.dept_no = d.dept_no AND d.hrd_dept = e.dept_no AND e.mcd_ctg = f.ctg_no AND f.ctg_name = '%s'
              AND a.doc_date BETWEEN ? AND ? AND a.store_no NOT IN %s
            GROUP BY a.doc_no, a.store_no, b.class_no
            """.formatted(category, EXCL_STORES);
    }
}
