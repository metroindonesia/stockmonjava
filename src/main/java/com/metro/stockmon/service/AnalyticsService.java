package com.metro.stockmon.service;

import com.metro.stockmon.model.UserStockState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class AnalyticsService {

    private static final String[] BULAN = {"Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"};

    private static final List<String> WIN_COLS = List.of(
            "store_code", "sku_no", "sku_desc", "class_name", "bom_start", "in_po", "in_ist", "in_adj", "out_q",
            "sales_win", "eom_calc", "old_q", "new_q", "unit_cost", "old_cost", "new_cost", "recd", "po_dt", "dis"
    );

    private static final Map<String, String> TYPE_LABEL = Map.of(
            "01", "ADJ QTY",
            "02", "PO",
            "05", "IST IN",
            "06", "IST OUT",
            "07", "RETUR/DO",
            "08", "RECLASS",
            "09", "SALES",
            "12", "PRICE CHANGE",
            "15", "WRITE-OFF"
    );

    private static final Map<String, String[]> STORE_MAP = Map.ofEntries(
            Map.entry("20", new String[]{"MBS", "METRO BANDUNG SUPERMALL"}),
            Map.entry("53", new String[]{"MCP", "METRO CENTRE POINT"}),
            Map.entry("25", new String[]{"MCS", "METRO CIPUTRA WORLD SURABAYA"}),
            Map.entry("15", new String[]{"MGC", "METRO GANDARIA CITY"}),
            Map.entry("18", new String[]{"MMC", "METRO MARGO CITY"}),
            Map.entry("52", new String[]{"MMT", "METRO MANADO TOWNSQUARE"}),
            Map.entry("10", new String[]{"MPI", "METRO PONDOK INDAH"}),
            Map.entry("16", new String[]{"MPM", "METRO PURI MALL"}),
            Map.entry("21", new String[]{"MPS", "METRO PARK SOLO"}),
            Map.entry("19", new String[]{"MRP", "METRO RESINDA PARK"}),
            Map.entry("11", new String[]{"MSS", "METRO SENAYAN SQUARE"}),
            Map.entry("14", new String[]{"MTB", "METRO TRANS BINTARO"}),
            Map.entry("17", new String[]{"MTC", "METRO TRANS PARK CIBUBUR"}),
            Map.entry("27", new String[]{"MTI", "METRO TRANS ICON"}),
            Map.entry("50", new String[]{"MTM", "METRO TRANS MAKASAR"})
    );

    @Value("${app.category:COSMETIC}")
    private String category;

    @Value("${app.lastrecv-months:24}")
    private int lastrecvMonths;

    public static String scode(String no) {
        String[] v = STORE_MAP.get(no);
        return v != null ? v[0] : no;
    }

    public static String sname(String no) {
        String[] v = STORE_MAP.get(no);
        return v != null ? v[1] : "";
    }

    private static String plabel(String p) {
        int m = Integer.parseInt(p.substring(4, 6));
        return "1 " + BULAN[m - 1] + " " + p.substring(0, 4);
    }

    private static LocalDate defaultAsof(String period) {
        int y = Integer.parseInt(period.substring(0, 4));
        int m = Integer.parseInt(period.substring(4, 6));
        LocalDate eom = YearMonth.of(y, m).atEndOfMonth();
        LocalDate yest = LocalDate.now().minusDays(1);
        return eom.isBefore(yest) ? eom : yest;
    }

    private static int[] daysCovered(String period, LocalDate cut) {
        int y = Integer.parseInt(period.substring(0, 4));
        int m = Integer.parseInt(period.substring(4, 6));
        int dim = YearMonth.of(y, m).lengthOfMonth();
        if (cut != null && cut.getYear() == y && cut.getMonthValue() == m) {
            return new int[]{cut.getDayOfMonth(), dim};
        }
        LocalDate today = LocalDate.now();
        YearMonth ym = YearMonth.of(y, m);
        YearMonth cur = YearMonth.from(today);
        if (ym.isBefore(cur)) return new int[]{dim, dim};
        if (ym.equals(cur)) return new int[]{Math.max(1, today.getDayOfMonth() - 1), dim};
        return new int[]{dim, dim};
    }

    private record CutParse(LocalDate cut, LocalDate asofDefault, String err) {}

    private CutParse parseCut(Map<String, String> f, String period, Map<String, Object> meta) {
        LocalDate dflt = defaultAsof(period);
        String raw = str(f.get("asof"));
        if (raw.isEmpty()) return new CutParse(null, dflt, null);
        LocalDate a = parseDate(raw);
        if (a == null) return new CutParse(null, dflt, "Tanggal posisi tidak valid.");
        int y = Integer.parseInt(period.substring(0, 4));
        int m = Integer.parseInt(period.substring(4, 6));
        LocalDate first = LocalDate.of(y, m, 1);
        if (!a.isBefore(dflt)) return new CutParse(null, dflt, null);
        if (a.isBefore(first)) {
            return new CutParse(null, dflt,
                    "Tanggal posisi harus di bulan aktif (" + BULAN[m - 1] + " " + y + "). Untuk bulan lain, ganti Bulan terakhir lalu Refresh.");
        }
        LocalDate dfrom = parseDate(meta.getOrDefault("dt_req_from", meta.get("dt_from")));
        LocalDate dto = parseDate(meta.getOrDefault("dt_req_to", meta.get("dt_to")));
        String refStr = str(meta.getOrDefault("refreshed_at", meta.get("refreshed")));
        LocalDate ref = parseDate(refStr);
        if (dfrom == null) dfrom = LocalDate.of(2100, 1, 1);
        if (dto == null) dto = LocalDate.of(1900, 1, 1);
        if (ref == null) ref = LocalDate.of(1900, 1, 1);
        if (dfrom.isAfter(a.plusDays(1)) || dto.isBefore(ref.minusDays(1))) {
            LocalDate nxt = a.plusDays(1);
            String dmy = String.format("%02d-%02d-%04d", nxt.getDayOfMonth(), nxt.getMonthValue(), nxt.getYear());
            return new CutParse(null, dflt,
                    "Detail transaksi harian yang tersimpan tidak mencakup " + dmy + " s/d hari refresh. Klik Refresh dulu.");
        }
        return new CutParse(a, dflt, null);
    }

    private record ReconResult(List<Map<String, Object>> rows, String istNote, int missing, String tin) {}

    private ReconResult recon(List<Map<String, Object>> mv, List<Map<String, Object>> dtx, String period) {
        Map<String, Map<String, Double>> dtPivot = new HashMap<>();
        for (Map<String, Object> r : dtx) {
            if (!period.equals(str(r.get("period")))) continue;
            String key = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
            String type = zfill2(str(r.get("type")));
            dtPivot.computeIfAbsent(key, k -> new HashMap<>())
                    .merge(type, num(r.get("qty")), (a, b) -> (a == null ? 0.0 : a) + (b == null ? 0.0 : b));
        }

        Map<String, Map<String, Object>> mvMap = new HashMap<>();
        for (Map<String, Object> r : mv) {
            mvMap.put(str(r.get("store_no")) + "|" + str(r.get("sku_no")), r);
        }

        Set<String> allKeys = new HashSet<>(mvMap.keySet());
        allKeys.addAll(dtPivot.keySet());

        List<Map<String, Object>> rows = new ArrayList<>();
        String[][] pairs = {{"PO", "po", "02"}, {"DO", "do", "07"}, {"Sales", "sales", "09"}, {"Stock Adj", "stk_adj", "01"}};
        for (String[] p : pairs) {
            double sumMv = 0, sumDt = 0;
            int diffCnt = 0;
            for (String k : allKeys) {
                Map<String, Object> mr = mvMap.get(k);
                Map<String, Double> dr = dtPivot.get(k);
                double vm = mr != null ? num(mr.get(p[1])) : 0;
                double vd = dr != null ? dr.getOrDefault(p[2], 0.0) : 0;
                sumMv += vm;
                sumDt += vd;
                if (Math.abs(vm - vd) > 1e-6) diffCnt++;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", p[0]);
            row.put("mv", sumMv);
            row.put("dt", sumDt);
            row.put("rows_diff", diffCnt);
            rows.add(row);
        }

        int in05 = 0, in06 = 0, out06 = 0, out05 = 0;
        double sumIstIn = 0, sumIstOut = 0, sum05 = 0, sum06 = 0;
        for (String k : allKeys) {
            Map<String, Object> mr = mvMap.get(k);
            Map<String, Double> dr = dtPivot.get(k);
            double vin = mr != null ? num(mr.get("ist_in")) : 0;
            double vout = mr != null ? num(mr.get("ist_out")) : 0;
            double v05 = dr != null ? dr.getOrDefault("05", 0.0) : 0;
            double v06 = dr != null ? dr.getOrDefault("06", 0.0) : 0;
            sumIstIn += vin;
            sumIstOut += vout;
            sum05 += v05;
            sum06 += v06;
            if (Math.abs(vin - v05) > 1e-6) in05++;
            if (Math.abs(vin - v06) > 1e-6) in06++;
            if (Math.abs(vout - v06) > 1e-6) out06++;
            if (Math.abs(vout - v05) > 1e-6) out05++;
        }

        String istNote, tin;
        int rin, rout;
        double dtIn, dtOut;
        if (in05 <= in06) {
            istNote = "ist_in = tipe 05, ist_out = tipe 06 (sesuai konfirmasi IT; label di file Excel terbalik)";
            rin = in05; rout = out06; tin = "05";
            dtIn = sum05; dtOut = sum06;
        } else {
            istNote = "PERHATIAN: data menunjukkan ist_in = tipe 06, berbeda dari konfirmasi IT (05 = IST IN)";
            rin = in06; rout = out05; tin = "06";
            dtIn = sum06; dtOut = sum05;
        }
        rows.add(Map.of("item", "IST In", "mv", sumIstIn, "dt", dtIn, "rows_diff", rin));
        rows.add(Map.of("item", "IST Out", "mv", sumIstOut, "dt", dtOut, "rows_diff", rout));

        int missing = 0;
        for (String k : dtPivot.keySet()) {
            if (!mvMap.containsKey(k)) missing++;
        }
        return new ReconResult(rows, istNote, missing, tin);
    }

    private record RollbackResult(List<Map<String, Object>> mvAll, List<Map<String, Object>> dtAll, Map<String, Object> info) {}

    private RollbackResult rollback(List<Map<String, Object>> mvOrig, List<Map<String, Object>> dtOrig, String period, LocalDate cut) {
        List<Map<String, Object>> mvp = mvOrig.stream().filter(r -> period.equals(str(r.get("period")))).toList();
        List<Map<String, Object>> dtp = dtOrig.stream().filter(r -> period.equals(str(r.get("period")))).toList();
        String tin = dtp.isEmpty() ? "05" : recon(mvp, dtp, period).tin();
        String tout = "05".equals(tin) ? "06" : "05";

        Map<String, Map<String, Double>> aftPivot = new HashMap<>();
        int aftRows = 0;
        double aftSales = 0, aftPo = 0;
        for (Map<String, Object> r : dtp) {
            LocalDate dd = parseDate(r.get("doc_date"));
            if (dd != null && dd.isAfter(cut)) {
                aftRows++;
                String t = zfill2(str(r.get("type")));
                double q = num(r.get("qty"));
                if ("09".equals(t)) aftSales += q;
                if ("02".equals(t)) aftPo += q;
                String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
                aftPivot.computeIfAbsent(k, x -> new HashMap<>()).merge(t, q, (a, b) -> (a == null ? 0.0 : a) + (b == null ? 0.0 : b));
            }
        }

        List<Map<String, Object>> mvNew = new ArrayList<>(mvOrig.size());
        for (Map<String, Object> r : mvOrig) {
            if (!period.equals(str(r.get("period")))) {
                mvNew.add(r);
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(r);
            String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
            Map<String, Double> p = aftPivot.getOrDefault(k, Map.of());
            double d02 = p.getOrDefault("02", 0.0);
            double d07 = p.getOrDefault("07", 0.0);
            double dTin = p.getOrDefault(tin, 0.0);
            double dTout = p.getOrDefault(tout, 0.0);
            double d09 = p.getOrDefault("09", 0.0);
            double d01 = p.getOrDefault("01", 0.0);
            double d15 = p.getOrDefault("15", 0.0);

            copy.put("po", num(r.get("po")) - d02);
            copy.put("do", num(r.get("do")) - d07);
            copy.put("ist_in", num(r.get("ist_in")) - dTin);
            copy.put("ist_out", num(r.get("ist_out")) - dTout);
            copy.put("sales", num(r.get("sales")) - d09);
            copy.put("stk_adj", num(r.get("stk_adj")) - d01);
            copy.put("wrt_off", num(r.get("wrt_off")) - d15);
            double delta = d02 - d07 + dTin - dTout - d15 + d01 - d09;
            copy.put("eom_calc", num(r.get("eom_calc")) - delta);
            mvNew.add(copy);
        }

        List<Map<String, Object>> dtNew = dtOrig.stream().filter(r -> {
            if (!period.equals(str(r.get("period")))) return true;
            LocalDate dd = parseDate(r.get("doc_date"));
            return dd == null || !dd.isAfter(cut);
        }).toList();

        return new RollbackResult(mvNew, dtNew, Map.of("rows", aftRows, "sales", aftSales, "po", aftPo));
    }

    private List<Map<String, Object>> filt(List<Map<String, Object>> rows, Map<String, String> f) {
        String fCtg = str(f.get("ctg_name"));
        String fDept = getDeptFilter(f);
        String fStore = getStoreFilter(f);
        String fBrand = getBrandFilter(f);

        return rows.stream().filter(r -> {
            if (!fCtg.isEmpty() && !"ALL".equals(fCtg) && r.containsKey("ctg_name") && !fCtg.equals(str(r.get("ctg_name")))) return false;
            if (!fDept.isEmpty() && !"ALL".equals(fDept) && (r.containsKey("dept_name3") || r.containsKey("dept_name"))) {
                if (!fDept.equals(dept3(r))) return false;
            }
            if (!fStore.isEmpty() && !"ALL".equals(fStore) && r.containsKey("store_no") && !fStore.equals(str(r.get("store_no")))) return false;
            if (!fBrand.isEmpty() && !"ALL".equals(fBrand) && r.containsKey("class_name") && !fBrand.equals(str(r.get("class_name")))) return false;
            return true;
        }).toList();
    }

    private static String getDeptFilter(Map<String, String> f) {
        String v = str(f.get("dept_name3"));
        return v.isEmpty() ? str(f.get("dept")) : v;
    }

    private static String getStoreFilter(Map<String, String> f) {
        String v = str(f.get("store_no"));
        return v.isEmpty() ? str(f.get("store")) : v;
    }

    private static String getBrandFilter(Map<String, String> f) {
        String v = str(f.get("class_name"));
        return v.isEmpty() ? str(f.get("brand")) : v;
    }

    private static String dept3(Map<String, Object> r) {
        String d = str(r.get("dept_name3"));
        return d.isEmpty() ? str(r.get("dept_name")) : d;
    }

    public Map<String, Object> buildDashboard(UserStockState st, Map<String, String> filters) {
        if (!st.hasData()) {
            throw new IllegalStateException("Belum ada data. Klik Refresh dari Informix atau Import Excel.");
        }

        List<Map<String, Object>> mvAll = st.mv;
        List<Map<String, Object>> dtAll = st.dt != null ? st.dt : List.of();
        Map<String, Object> meta = backfillMeta(st);

        String period = str(filters.get("period"));
        if (period.isEmpty()) period = str(meta.getOrDefault("period", latestPeriod(mvAll)));

        CutParse cp = parseCut(filters, period, meta);
        LocalDate cut = cp.cut();
        Map<String, Object> cutInfo = null;
        if (cut != null) {
            RollbackResult rb = rollback(mvAll, dtAll, period, cut);
            mvAll = rb.mvAll();
            dtAll = rb.dtAll();
            cutInfo = rb.info();
        }

        final String activePeriod = period;
        List<Map<String, Object>> mvFiltered = filt(
                mvAll.stream().filter(r -> activePeriod.equals(str(r.get("period")))).toList(),
                filters);
        List<Map<String, Object>> hist = filt(
                mvAll.stream().filter(r -> str(r.get("period")).compareTo(activePeriod) <= 0).toList(),
                filters);
        List<Map<String, Object>> dtx = filt(dtAll, filters);

        int[] dc = daysCovered(period, cut);
        int days = dc[0], dim = dc[1];

        // Copy mv rows so we can enrich computed columns cleanly
        List<Map<String, Object>> mv = new ArrayList<>(mvFiltered.size());
        for (Map<String, Object> r : mvFiltered) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            String sno = str(r.get("store_no"));
            double eom = num(r.get("eom_calc"));
            double cost = num(r.get("unit_cost"));
            double rtl = num(r.get("unit_rtl"));
            double sales = num(r.get("sales"));
            double istIn = num(r.get("ist_in"));
            double istOut = num(r.get("ist_out"));

            m.put("dept_name3", dept3(r));
            m.put("store_code", scode(sno));
            m.put("ist_net", istIn - istOut);
            m.put("eom_cost", eom * cost);
            m.put("eom_rtl", eom * rtl);
            m.put("sales_rtl", sales * rtl);
            m.put("has_stock", eom > 0 ? 1 : 0);
            m.put("neg", eom < 0 ? 1 : 0);
            mv.add(m);
        }

        ReconResult recRes = dtx.isEmpty() ? recon(mv, List.of(), period) : recon(mv, dtx, period);
        String tin = dtx.isEmpty() ? "05" : recRes.tin();

        // First aging pass (populates recv_date, age, mns)
        Map<String, Object> aging = buildAging(mv, hist, period, st.lr, tin, cut, false);
        double new1 = numParam(filters, "new1", 14);
        double new2 = numParam(filters, "new2", 30);
        LocalDate asof = LocalDate.parse(str(aging.get("asof")));

        // Last receive from Doc Trx (PO 02 or IST in `tin`, qty > 0, update_dte <= asof + 1)
        Map<String, LocalDate> dtRecvMax = new HashMap<>();
        Map<String, LocalDate> dtPoMax = new HashMap<>();
        LocalDate asofPlus1 = asof.plusDays(1);
        for (Map<String, Object> r : dtx) {
            String t = zfill2(str(r.get("type")));
            if (num(r.get("qty")) <= 0) continue;
            LocalDate u = parseDate(r.get("update_dte"));
            if (u == null || u.isAfter(asofPlus1)) continue;
            String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
            if ("02".equals(t) || tin.equals(t)) {
                dtRecvMax.merge(k, u, (a, b) -> a.isAfter(b) ? a : b);
            }
            if ("02".equals(t)) {
                dtPoMax.merge(k, u, (a, b) -> a.isAfter(b) ? a : b);
            }
        }

        Map<String, LocalDate> lrPoMax = new HashMap<>();
        if (st.lr != null) {
            for (Map<String, Object> r : st.lr) {
                if (!"02".equals(zfill2(str(r.get("type"))))) continue;
                LocalDate ld = parseDate(r.get("last_dt"));
                if (ld == null) continue;
                String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
                lrPoMax.merge(k, ld, (a, b) -> a.isAfter(b) ? a : b);
            }
        }

        boolean oldOk = days >= new2;
        for (Map<String, Object> m : mv) {
            String k = str(m.get("store_no")) + "|" + str(m.get("sku_no"));
            LocalDate rd = (LocalDate) m.get("_recv_date");
            LocalDate dtr = dtRecvMax.get(k);
            LocalDate recvLast = maxDate(rd, dtr);
            m.put("_recv_last", recvLast);

            Double dis = recvLast != null ? (double) ChronoUnit.DAYS.between(recvLast, asof) : null;
            if (dis == null && (num(m.get("po")) + num(m.get("ist_in"))) > 0) {
                dis = new2;
            }
            m.put("dis", dis != null ? dis.intValue() : null);

            LocalDate poLast = maxDate(lrPoMax.get(k), dtPoMax.get(k));
            m.put("_po_last", poLast);

            double eom = num(m.get("eom_calc"));
            double sales = num(m.get("sales"));
            double bom = num(m.get("bom"));
            double cost = num(m.get("unit_cost"));
            boolean nos = eom > 0 && sales <= 0;

            double oldQ = oldOk ? Math.max(0, Math.min(Math.max(0, bom), eom)) : 0;
            double newQ = eom - oldQ;
            boolean isNew = newQ > 0;
            boolean disLeNew2 = dis != null && dis <= new2;
            boolean gDeadNew = isNew && !disLeNew2;

            double qDead = nos ? (oldQ + (gDeadNew ? newQ : 0)) : 0;
            double qMid = (nos && isNew && dis != null && dis > new1 && dis <= new2) ? newQ : 0;
            double qNew = (nos && isNew && dis != null && dis <= new1) ? newQ : 0;

            m.put("q_dead", qDead);
            m.put("q_mid", qMid);
            m.put("q_new", qNew);
            m.put("dead", qDead > 0 ? 1 : 0);
            m.put("dead_mid", qMid > 0 ? 1 : 0);
            m.put("dead_new", qNew > 0 ? 1 : 0);
            m.put("dead_cost", qDead * cost);
            m.put("dead_mid_cost", qMid * cost);
            m.put("dead_new_cost", qNew * cost);
        }

        // Second aging pass (caps mns by dis)
        aging = buildAging(mv, hist, period, st.lr, tin, cut, true);

        // Lead time & Replenishment
        List<Map<String, Object>> ltDocs = buildLtDocs(st.mv, st.pol, filters);
        Map<String, Object> lt = buildLeadtime(ltDocs);
        Map<String, Object> repl = buildRepl(mv, hist, filters, cut, ltDocs);

        // Window (Stok Tanpa Sales)
        LocalDate today = LocalDate.now();
        YearMonth ym = YearMonth.of(Integer.parseInt(period.substring(0, 4)), Integer.parseInt(period.substring(4, 6)));
        boolean running = !ym.isBefore(YearMonth.from(today));
        String defaultStart = running ? StockDataService.periodAdd(period, -1) : period;
        String wsel = str(filters.get("win"));
        String winStart = (wsel.isEmpty() || "month".equals(wsel)) ? defaultStart : wsel;
        String ageMode = "all".equals(str(filters.get("wage"))) ? "all" : "30";
        Map<String, Object> win = buildWindow(st, mv, hist, period, winStart, asof, ageMode, new2);
        win.put("default", defaultStart);
        win.put("mode", "month".equals(wsel) ? "month" : (!wsel.isEmpty() ? "custom" : "default"));

        // KPIs
        double tBom = 0, tPo = 0, tPoCost = 0, tDo = 0, tIstIn = 0, tIstOut = 0, tWrt = 0, tAdj = 0;
        double tSales = 0, tSalesRtl = 0, tEom = 0, tEomCost = 0, tEomRtl = 0;
        int negRows = 0, deadRows = 0, deadNewRows = 0, deadMidRows = 0;
        double negQty = 0, negCost = 0, deadCost = 0, deadNewCost = 0, deadMidCost = 0;
        Set<String> skuStock = new HashSet<>();

        int eomMismatch = 0, bomNegRows = 0, rtlZero = 0, costGtRtl = 0, zeroRows = 0;
        double bomNegQty = 0;
        Set<String> seenKeys = new HashSet<>();
        int dup = 0;

        List<Map<String, Object>> negList = new ArrayList<>();

        for (Map<String, Object> m : mv) {
            double bom = num(m.get("bom")), po = num(m.get("po")), d0 = num(m.get("do"));
            double istIn = num(m.get("ist_in")), istOut = num(m.get("ist_out"));
            double wrt = num(m.get("wrt_off")), adj = num(m.get("stk_adj")), sales = num(m.get("sales"));
            double eom = num(m.get("eom_calc")), cost = num(m.get("unit_cost")), rtl = num(m.get("unit_rtl"));

            tBom += bom; tPo += po; tPoCost += po * cost; tDo += d0;
            tIstIn += istIn; tIstOut += istOut; tWrt += wrt; tAdj += adj;
            tSales += sales; tSalesRtl += num(m.get("sales_rtl"));
            tEom += eom; tEomCost += num(m.get("eom_cost")); tEomRtl += num(m.get("eom_rtl"));

            if (eom > 0) skuStock.add(str(m.get("sku_no")));
            if (eom < 0) {
                negRows++;
                negQty += eom;
                negCost += eom * cost;
                Map<String, Object> nr = new LinkedHashMap<>();
                for (String c : List.of("store_no", "store_code", "sku_no", "sku_desc", "class_name",
                        "unit_cost", "bom", "po", "do", "ist_in", "ist_out", "wrt_off", "stk_adj", "sales", "eom_calc")) {
                    nr.put(c, c.endsWith("_no") || c.endsWith("_code") || c.endsWith("_desc") || c.endsWith("_name")
                            ? str(m.get(c)) : num(m.get(c)));
                }
                nr.put("bom_neg", bom < 0);
                negList.add(nr);
            }
            deadRows += (int) num(m.get("dead"));
            deadCost += num(m.get("dead_cost"));
            deadNewRows += (int) num(m.get("dead_new"));
            deadNewCost += num(m.get("dead_new_cost"));
            deadMidRows += (int) num(m.get("dead_mid"));
            deadMidCost += num(m.get("dead_mid_cost"));

            double calc = bom + po - d0 + istIn - istOut - wrt + adj - sales;
            if (Math.abs(calc - eom) > 1e-5) eomMismatch++;
            if (!seenKeys.add(str(m.get("store_no")) + "|" + str(m.get("sku_no")) + "|" + str(m.get("period")))) dup++;
            if (bom < 0) { bomNegRows++; bomNegQty += bom; }
            if (rtl <= 0) rtlZero++;
            if (cost > rtl) costGtRtl++;
            double absSum = Math.abs(bom) + Math.abs(po) + Math.abs(d0) + Math.abs(istIn) + Math.abs(istOut)
                    + Math.abs(wrt) + Math.abs(adj) + Math.abs(sales) + Math.abs(eom);
            if (absSum == 0) zeroRows++;
        }

        negList.sort(Comparator.comparingDouble(r -> num(r.get("eom_calc"))));

        double avail = tBom + tPo + Math.max(0, tIstIn - tIstOut);
        double wk = days > 0 ? (tSales / days * 7.0) : 0;

        Map<String, Object> kpi = new LinkedHashMap<>();
        kpi.put("eom", tEom);
        kpi.put("eom_cost", tEomCost);
        kpi.put("eom_rtl", tEomRtl);
        kpi.put("bom", tBom);
        kpi.put("po", tPo);
        kpi.put("po_cost", tPoCost);
        kpi.put("do", tDo);
        kpi.put("ist_in", tIstIn);
        kpi.put("ist_out", tIstOut);
        kpi.put("wrt_off", tWrt);
        kpi.put("stk_adj", tAdj);
        kpi.put("sales", tSales);
        kpi.put("sales_rtl", tSalesRtl);
        kpi.put("st", avail > 0 ? (tSales / avail) : 0.0);
        kpi.put("woc", wk > 0 ? round1(tEom / wk) : null);
        kpi.put("neg_rows", negRows);
        kpi.put("neg_qty", negQty);
        kpi.put("neg_cost", negCost);
        kpi.put("dead_rows", deadRows);
        kpi.put("dead_cost", deadCost);
        kpi.put("dead_new_rows", deadNewRows);
        kpi.put("dead_new_cost", deadNewCost);
        kpi.put("dead_mid_rows", deadMidRows);
        kpi.put("dead_mid_cost", deadMidCost);
        kpi.put("new1", new1);
        kpi.put("new2", new2);
        kpi.put("sku_stock", skuStock.size());
        kpi.put("days", days);
        kpi.put("dim", dim);

        // Trail for negative stock
        Set<String> negKeys = new HashSet<>();
        for (Map<String, Object> nr : negList) {
            negKeys.add(str(nr.get("store_no")) + "|" + str(nr.get("sku_no")));
        }
        Map<String, List<Map<String, Object>>> trail = new LinkedHashMap<>();
        if (!negKeys.isEmpty()) {
            List<Map<String, Object>> relDt = new ArrayList<>();
            for (Map<String, Object> r : dtx) {
                String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
                if (negKeys.contains(k)) relDt.add(r);
            }
            relDt.sort(Comparator.comparing(r -> str(r.get("doc_date"))));
            for (Map<String, Object> r : relDt) {
                String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
                String t = zfill2(str(r.get("type")));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("date", str(r.get("doc_date")));
                item.put("post", str(r.get("update_dte")));
                item.put("type", TYPE_LABEL.getOrDefault(t, t));
                item.put("doc", str(r.get("doc_no")));
                item.put("qty", num(r.get("qty")));
                item.put("user", str(r.get("login_id")));
                trail.computeIfAbsent(k, x -> new ArrayList<>()).add(item);
            }
        }

        // Dead stock list (top 500 per group: dead, mid, new)
        List<Map<String, Object>> deadOut = new ArrayList<>();
        String[][] deadGroups = {{"dead", "q_dead"}, {"mid", "q_mid"}, {"new", "q_new"}};
        for (String[] dg : deadGroups) {
            List<Map<String, Object>> grpRows = new ArrayList<>();
            for (Map<String, Object> m : mv) {
                double qg = num(m.get(dg[1]));
                if (qg <= 0) continue;
                double uc = num(m.get("unit_cost"));
                LocalDate rl = (LocalDate) m.get("_recv_last");
                Map<String, Object> dr = new LinkedHashMap<>();
                dr.put("store_code", str(m.get("store_code")));
                dr.put("sku_no", str(m.get("sku_no")));
                dr.put("sku_desc", str(m.get("sku_desc")));
                dr.put("class_name", str(m.get("class_name")));
                dr.put("bom", num(m.get("bom")));
                dr.put("po", num(m.get("po")));
                dr.put("ist_in", num(m.get("ist_in")));
                dr.put("eom_calc", num(m.get("eom_calc")));
                dr.put("qty_grp", qg);
                dr.put("unit_cost", uc);
                dr.put("cost_grp", qg * uc);
                dr.put("recd", rl != null ? rl.toString() : null);
                dr.put("dis", m.get("dis"));
                dr.put("age", m.get("age"));
                dr.put("mns", m.get("mns"));
                dr.put("grp", dg[0]);
                grpRows.add(dr);
            }
            grpRows.sort((a, b) -> Double.compare(num(b.get("cost_grp")), num(a.get("cost_grp"))));
            deadOut.addAll(grpRows.subList(0, Math.min(500, grpRows.size())));
        }

        // PO posting lag (current period from dtx) + Daily sales + Manual sales
        int dtOtherPeriod = 0;
        Map<String, PoAgg> poDocs = new LinkedHashMap<>();
        Map<String, double[]> dailyMap = new TreeMap<>();
        double totalSalesDt = 0, manualSalesQty = 0;
        Map<String, UserManualAgg> manualByUser = new LinkedHashMap<>();

        for (Map<String, Object> r : dtx) {
            String p = str(r.get("period"));
            if (!activePeriod.equals(p)) {
                dtOtherPeriod++;
                continue;
            }
            String t = zfill2(str(r.get("type")));
            double q = num(r.get("qty"));
            LocalDate dd = parseDate(r.get("doc_date"));
            LocalDate ud = parseDate(r.get("update_dte"));

            if ("02".equals(t) && dd != null && ud != null) {
                String docNo = str(r.get("doc_no"));
                PoAgg pa = poDocs.computeIfAbsent(docNo, x -> new PoAgg(docNo, str(r.get("class_name")),
                        str(r.get("store_no")), str(r.get("login_id")), dd, ud));
                if (dd.isBefore(pa.doc)) pa.doc = dd;
                if (ud.isAfter(pa.post)) pa.post = ud;
                pa.qty += q;
            }

            if ("09".equals(t) && dd != null) {
                String dStr = dd.toString();
                String login = str(r.get("login_id"));
                boolean isManual = !"informix".equalsIgnoreCase(login);
                double[] dm = dailyMap.computeIfAbsent(dStr, x -> new double[2]);
                dm[0] += q;
                totalSalesDt += q;
                if (isManual) {
                    dm[1] += q;
                    manualSalesQty += q;
                    UserManualAgg ua = manualByUser.computeIfAbsent(login, UserManualAgg::new);
                    ua.qty += q;
                    ua.lines++;
                    ua.stores.add(scode(str(r.get("store_no"))));
                }
            }
        }

        Map<String, Object> lag = null;
        if (!poDocs.isEmpty()) {
            double sumLag = 0;
            int over7 = 0;
            List<Map<String, Object>> topPo = new ArrayList<>();
            for (PoAgg pa : poDocs.values()) {
                int l = (int) ChronoUnit.DAYS.between(pa.doc, pa.post);
                sumLag += l;
                if (l > 7) over7++;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("doc", pa.docNo);
                item.put("doc_date", pa.doc.toString());
                item.put("post", pa.post.toString());
                item.put("lag", l);
                item.put("qty", pa.qty);
                item.put("brand", pa.brand);
                item.put("store", scode(pa.store));
                item.put("user", pa.user);
                topPo.add(item);
            }
            topPo.sort((a, b) -> Integer.compare((int) b.get("lag"), (int) a.get("lag")));
            lag = new LinkedHashMap<>();
            lag.put("docs", poDocs.size());
            lag.put("avg", round1(sumLag / poDocs.size()));
            lag.put("over7", over7);
            lag.put("top", topPo.subList(0, Math.min(25, topPo.size())));
        }

        List<Map<String, Object>> daily = new ArrayList<>();
        for (var e : dailyMap.entrySet()) {
            daily.add(Map.of("date", e.getKey(), "qty", e.getValue()[0], "manual", e.getValue()[1]));
        }

        List<Map<String, Object>> manualUsers = manualByUser.values().stream()
                .map(u -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("user", u.user);
                    m.put("store", String.join(", ", u.stores));
                    m.put("qty", u.qty);
                    m.put("lines", u.lines);
                    return m;
                }).toList();

        Map<String, Object> health = new LinkedHashMap<>();
        health.put("eom_mismatch", eomMismatch);
        health.put("dup", dup);
        health.put("bom_neg_rows", bomNegRows);
        health.put("bom_neg_qty", bomNegQty);
        health.put("rtl_zero", rtlZero);
        health.put("cost_gt_rtl", costGtRtl);
        health.put("zero_rows", zeroRows);
        health.put("rows", mv.size());
        health.put("recon", recRes.rows());
        health.put("ist_note", recRes.istNote());
        health.put("dt_not_in_mv", recRes.missing());
        health.put("dt_other_period", dtOtherPeriod);
        health.put("manual_sales", Map.of(
                "qty", manualSalesQty,
                "pct", totalSalesDt != 0 ? (manualSalesQty / totalSalesDt) : 0.0,
                "by_user", manualUsers
        ));

        // Filter options (cascading from mvAll for activePeriod)
        Map<String, Object> opts = buildFilterOptions(mvAll, activePeriod, filters);

        // Aggregated tables
        List<Map<String, Object>> byBrand = aggTable(mv, List.of("dept_name3", "class_name"), days);
        List<Map<String, Object>> byStore = aggTable(mv, List.of("store_no", "store_code"), days);
        for (Map<String, Object> r : byStore) {
            r.put("store_name", sname(str(r.get("store_no"))));
        }
        List<Map<String, Object>> byDept = aggTable(mv, List.of("dept_name3"), days);

        st.winKey = buildWinKey(filters, meta);
        // "kpi" hanya ada bila jendela tanpa sales berhasil dihitung (data bulan awal sudah ditarik)
        st.drill = new UserStockState.DrillSnapshot(st.winKey, st.mv, mv, days,
                win.containsKey("kpi") ? st.winFullAll : List.of());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("meta", meta);
        result.put("period", period);
        result.put("kpi", kpi);
        result.put("asof", aging.get("asof"));
        result.put("asof_default", cp.asofDefault().toString());
        result.put("cut", cut != null ? cut.toString() : null);
        result.put("cut_info", cutInfo);
        result.put("cut_err", cp.err());
        result.put("health", health);
        result.put("opts", opts);
        result.put("by_brand", byBrand);
        result.put("by_store", byStore);
        result.put("by_dept", byDept);
        result.put("neg", negList);
        result.put("trail", trail);
        result.put("dead", deadOut);
        result.put("lag", lag);
        result.put("daily", daily);
        result.put("aging", aging);
        result.put("repl", repl);
        result.put("lt", lt);
        result.put("win", win);
        return result;
    }

    public Map<String, Object> buildWindrill(UserStockState st, Map<String, String> allParams) {
        if (!st.hasData()) throw new IllegalStateException("Belum ada data.");
        Map<String, String> baseF = new LinkedHashMap<>(allParams);
        String dStore = str(baseF.remove("d_store"));
        String dBrand = str(baseF.remove("d_brand"));
        String dDept = str(baseF.remove("d_dept"));

        Map<String, Object> meta = backfillMeta(st);
        String key = buildWinKey(baseF, meta);
        if (!key.equals(st.winKey) || st.winFullNos == null || st.winFullAll == null) {
            buildDashboard(st, baseF);
        }

        List<Map<String, Object>> full = st.winFullNos != null ? st.winFullNos : List.of();
        List<Map<String, Object>> allD = st.winFullAll != null ? st.winFullAll : List.of();

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : full) {
            if (!dStore.isEmpty() && !dStore.equals(str(r.get("store_code")))) continue;
            if (!dBrand.isEmpty() && !dBrand.equals(str(r.get("class_name")))) continue;
            if (!dDept.isEmpty() && !dDept.equals(str(r.get("dept_name3")))) continue;
            rows.add(projectWinCols(r));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);

        if (!dStore.isEmpty() && dBrand.isEmpty()) {
            List<Map<String, Object>> sub = allD.stream()
                    .filter(r -> dStore.equals(str(r.get("store_code"))))
                    .filter(r -> dDept.isEmpty() || dDept.equals(str(r.get("dept_name3"))))
                    .toList();
            List<Map<String, Object>> brands = groupWindow(sub, List.of("dept_name3", "class_name")).stream()
                    .filter(r -> num(r.get("old_cost")) > 0 || num(r.get("new_cost")) > 0)
                    .toList();
            out.put("brands", brands);
        } else if (!dBrand.isEmpty() && dStore.isEmpty()) {
            List<Map<String, Object>> sub = allD.stream()
                    .filter(r -> dBrand.equals(str(r.get("class_name"))))
                    .filter(r -> dDept.isEmpty() || dDept.equals(str(r.get("dept_name3"))))
                    .toList();
            List<Map<String, Object>> stores = groupWindow(sub, List.of("store_no", "store_code")).stream()
                    .filter(r -> num(r.get("old_cost")) > 0 || num(r.get("new_cost")) > 0)
                    .toList();
            for (Map<String, Object> r : stores) r.put("store_name", sname(str(r.get("store_no"))));
            out.put("stores", stores);
        }
        return out;
    }

    /** Drill-down tab Per Toko (toko > brand > SKU) dan Per Brand (brand > toko > SKU), periode aktif. */
    public Map<String, Object> buildMvdrill(UserStockState st, Map<String, String> allParams) {
        if (!st.hasData()) throw new IllegalStateException("Belum ada data.");
        Map<String, String> baseF = new LinkedHashMap<>(allParams);
        String dStore = str(baseF.remove("d_store"));
        String dBrand = str(baseF.remove("d_brand"));
        String dDept = str(baseF.remove("d_dept"));
        if (dStore.isEmpty() && dBrand.isEmpty()) {
            throw new IllegalArgumentException("Pilih toko atau brand.");
        }

        String key = buildWinKey(baseF, backfillMeta(st));
        UserStockState.DrillSnapshot snap = st.drill;
        if (snap == null || snap.mvSource() != st.mv || !snap.key().equals(key)) {
            buildDashboard(st, baseF);
            snap = st.drill;
        }

        java.util.function.Predicate<Map<String, Object>> hit = r ->
                (dStore.isEmpty() || dStore.equals(str(r.get("store_code"))))
                        && (dBrand.isEmpty() || dBrand.equals(str(r.get("class_name"))))
                        && (dDept.isEmpty() || dDept.equals(str(r.get("dept_name3"))));
        List<Map<String, Object>> sub = snap.mv().stream().filter(hit).toList();
        List<Map<String, Object>> win = snap.window().stream().filter(hit).toList();

        // Level 1: toko -> per brand, brand -> per toko
        List<String> keys = dStore.isEmpty() ? List.of("store_no", "store_code") : List.of("dept_name3", "class_name");
        Map<String, Map<String, Object>> winByKey = new HashMap<>();
        for (Map<String, Object> w : groupWindow(win, keys)) winByKey.put(joinKey(w, keys), w);
        List<Map<String, Object>> lvl = aggTable(sub, keys, snap.days());
        for (Map<String, Object> r : lvl) {
            Map<String, Object> w = winByKey.getOrDefault(joinKey(r, keys), Map.of());
            double wCost = num(w.get("old_cost"));
            double eomCost = num(r.get("eom_cost"));
            if (dStore.isEmpty()) r.put("store_name", sname(str(r.get("store_no"))));
            r.put("w_rows", (int) num(w.get("old_rows")));
            r.put("w_q", num(w.get("old_q")));
            r.put("w_cost", wCost);
            r.put("w_pct", eomCost != 0 ? wCost / eomCost : 0.0);
        }

        // Level 2: SKU x toko
        List<String> skuKeys = List.of("store_no", "store_code", "sku_no", "sku_desc", "dept_name3", "class_name");
        List<String> idKeys = List.of("store_no", "sku_no");
        Map<String, Map<String, Object>> winBySku = new HashMap<>();
        for (Map<String, Object> w : win) winBySku.put(joinKey(w, idKeys), w);
        Map<String, Map<String, Object>> mvBySku = new HashMap<>();
        for (Map<String, Object> m : sub) mvBySku.put(joinKey(m, idKeys), m);
        List<Map<String, Object>> rows = aggTable(sub, skuKeys, snap.days());
        for (Map<String, Object> r : rows) {
            String k = joinKey(r, idKeys);
            Map<String, Object> w = winBySku.getOrDefault(k, Map.of());
            r.put("old_q", num(w.get("old_q")));
            r.put("old_cost", num(w.get("old_cost")));
            Map<String, Object> m = mvBySku.getOrDefault(k, Map.of());
            r.put("dis", m.get("dis"));
            r.put("recd", m.get("_recv_last") != null ? m.get("_recv_last").toString() : null);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lvl", lvl);
        out.put("rows", rows);
        return out;
    }

    private static String joinKey(Map<String, Object> r, List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (String k : keys) sb.append(str(r.get(k))).append('|');
        return sb.toString();
    }

    private String buildWinKey(Map<String, String> f, Map<String, Object> meta) {
        TreeMap<String, String> sorted = new TreeMap<>(f);
        return sorted + "|" + meta.get("refreshed_at");
    }

    private List<Map<String, Object>> aggTable(List<Map<String, Object>> rows, List<String> keys, int days) {
        Map<String, double[]> sums = new LinkedHashMap<>();
        Map<String, Map<String, Object>> keyVals = new LinkedHashMap<>();

        for (Map<String, Object> r : rows) {
            StringBuilder kb = new StringBuilder();
            for (String k : keys) kb.append(str(r.get(k))).append("|");
            String gk = kb.toString();
            if (!keyVals.containsKey(gk)) {
                Map<String, Object> kv = new LinkedHashMap<>();
                for (String k : keys) kv.put(k, str(r.get(k)));
                keyVals.put(gk, kv);
            }
            double[] v = sums.computeIfAbsent(gk, x -> new double[14]);
            v[0] += num(r.get("bom"));
            v[1] += num(r.get("po"));
            v[2] += num(r.get("ist_net"));
            v[3] += num(r.get("sales"));
            v[4] += num(r.get("eom_calc"));
            v[5] += num(r.get("eom_cost"));
            v[6] += num(r.get("eom_rtl"));
            v[7] += num(r.get("sales_rtl"));
            v[8] += num(r.get("has_stock"));
            v[9] += num(r.get("dead"));
            v[10] += num(r.get("dead_cost"));
            v[11] += num(r.get("neg"));
            v[12] += num(r.get("dead_new"));
            v[13] += num(r.get("dead_new_cost"));
        }

        // Also mid_cost & sku_mid
        Map<String, double[]> midSums = new HashMap<>();
        for (Map<String, Object> r : rows) {
            StringBuilder kb = new StringBuilder();
            for (String k : keys) kb.append(str(r.get(k))).append("|");
            double[] mv = midSums.computeIfAbsent(kb.toString(), x -> new double[2]);
            mv[0] += num(r.get("dead_mid"));
            mv[1] += num(r.get("dead_mid_cost"));
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : sums.entrySet()) {
            String gk = e.getKey();
            double[] v = e.getValue();
            double[] mv = midSums.getOrDefault(gk, new double[2]);
            Map<String, Object> m = new LinkedHashMap<>(keyVals.get(gk));
            double avail = v[0] + v[1] + Math.max(0, v[2]);
            double st = avail > 0 ? (v[3] / avail) : 0.0;
            double wkSales = days > 0 ? (v[3] / days * 7.0) : 0.0;
            Double woc = wkSales > 0 ? round1(v[4] / wkSales) : null;

            m.put("bom", v[0]);
            m.put("po", v[1]);
            m.put("ist_net", v[2]);
            m.put("sales", v[3]);
            m.put("eom", v[4]);
            m.put("eom_cost", v[5]);
            m.put("eom_rtl", v[6]);
            m.put("sales_rtl", v[7]);
            m.put("sku_stock", (int) v[8]);
            m.put("sku_dead", (int) v[9]);
            m.put("dead_cost", v[10]);
            m.put("neg", (int) v[11]);
            m.put("sku_new", (int) v[12]);
            m.put("new_cost", v[13]);
            m.put("sku_mid", (int) mv[0]);
            m.put("mid_cost", mv[1]);
            m.put("st", st);
            m.put("woc", woc);
            out.add(m);
        }
        out.sort((a, b) -> Double.compare(num(b.get("eom_cost")), num(a.get("eom_cost"))));
        return out;
    }

    private Map<String, Object> buildAging(List<Map<String, Object>> mv,
                                           List<Map<String, Object>> hist,
                                           String period,
                                           List<Map<String, Object>> lr,
                                           String tin,
                                           LocalDate cut,
                                           boolean capByDis) {
        LocalDate asof = cut != null ? cut : defaultAsof(period);
        String src;
        LocalDate lrFrom = null;
        String noneLabel;
        List<int[]> bkRanges = new ArrayList<>();
        List<String> bkNames = new ArrayList<>();

        bkNames.add("0-90"); bkRanges.add(new int[]{0, 90});
        bkNames.add("91-180"); bkRanges.add(new int[]{91, 180});
        bkNames.add("181-365"); bkRanges.add(new int[]{181, 365});

        if (lr != null && !lr.isEmpty()) {
            src = "sku_mv";
            Map<String, LocalDate> lastMap = new HashMap<>();
            for (Map<String, Object> r : lr) {
                LocalDate fd = parseDate(r.get("first_dt"));
                if (fd != null && (lrFrom == null || fd.isBefore(lrFrom))) lrFrom = fd;
                String t = zfill2(str(r.get("type")));
                if (!"02".equals(t) && !tin.equals(t)) continue;
                LocalDate ld = parseDate(r.get("last_dt"));
                if (ld == null || ld.isAfter(asof)) continue;
                String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
                lastMap.merge(k, ld, (a, b) -> a.isAfter(b) ? a : b);
            }
            for (Map<String, Object> m : mv) {
                String k = str(m.get("store_no")) + "|" + str(m.get("sku_no"));
                m.put("_recv_date", lastMap.get(k));
            }
            noneLabel = "> " + lastrecvMonths + " bln";
            int top = (int) (lastrecvMonths * 30.5);
            bkNames.add("366-" + top); bkRanges.add(new int[]{366, 1_000_000});
        } else {
            src = "dm_skuol";
            for (Map<String, Object> m : mv) {
                m.put("_recv_date", parseDate(m.get("lst_recd_date")));
            }
            noneLabel = "Tanpa tgl";
            bkNames.add(">365"); bkRanges.add(new int[]{366, 1_000_000});
        }

        List<String> loaded = hist.stream().map(r -> str(r.get("period"))).distinct().sorted().toList();
        int nLoaded = loaded.size();

        // Consecutive months without sales counting backwards from selected period
        Map<String, Map<String, Double>> salesPivot = new HashMap<>();
        for (Map<String, Object> r : hist) {
            String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
            salesPivot.computeIfAbsent(k, x -> new HashMap<>())
                    .merge(str(r.get("period")), num(r.get("sales")), (a, b) -> (a == null ? 0.0 : a) + (b == null ? 0.0 : b));
        }

        boolean hasDates = false;
        for (Map<String, Object> m : mv) {
            LocalDate rd = (LocalDate) m.get("_recv_date");
            if (rd != null) {
                hasDates = true;
                m.put("age", (int) ChronoUnit.DAYS.between(rd, asof));
            } else {
                m.put("age", null);
            }

            String k = str(m.get("store_no")) + "|" + str(m.get("sku_no"));
            Map<String, Double> sp = salesPivot.getOrDefault(k, Map.of());
            int mns = nLoaded;
            for (int i = 0; i < nLoaded; i++) {
                String p = loaded.get(nLoaded - 1 - i);
                if (sp.getOrDefault(p, 0.0) != 0.0) {
                    mns = i;
                    break;
                }
            }
            if (capByDis && m.get("dis") != null) {
                int disVal = ((Number) m.get("dis")).intValue();
                int inStore = Math.max(1, (int) Math.ceil(disVal / 30.5));
                mns = Math.min(mns, inStore);
            }
            m.put("mns", mns);
        }

        List<String> allBuckets = new ArrayList<>(bkNames);
        allBuckets.add(noneLabel);

        List<Map<String, Object>> stRows = mv.stream().filter(r -> num(r.get("eom_calc")) > 0).toList();
        for (Map<String, Object> r : stRows) {
            Integer age = (Integer) r.get("age");
            String bkt = noneLabel;
            if (age != null) {
                bkt = age > 365 ? bkNames.get(bkNames.size() - 1) : bkNames.get(0);
                for (int i = 0; i < bkRanges.size(); i++) {
                    int[] rg = bkRanges.get(i);
                    if (age >= rg[0] && age <= rg[1]) {
                        bkt = bkNames.get(i);
                        break;
                    }
                }
            }
            r.put("_bucket", bkt);
        }

        Map<String, Object> tot = buildAgingGroupRow(stRows, allBuckets, nLoaded, Map.of());
        List<Map<String, Object>> byBrand = groupAging(stRows, List.of("dept_name3", "class_name"), allBuckets, nLoaded);
        List<Map<String, Object>> byStore = groupAging(stRows, List.of("store_no"), allBuckets, nLoaded);
        for (Map<String, Object> r : byStore) {
            r.put("store_code", scode(str(r.get("store_no"))));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("has_dates", hasDates);
        out.put("source", src);
        out.put("none_label", noneLabel);
        out.put("lr_from", lrFrom != null ? lrFrom.toString() : null);
        out.put("months_loaded", nLoaded);
        out.put("periods", loaded);
        out.put("asof", asof.toString());
        out.put("buckets", allBuckets);
        out.put("total", tot);
        out.put("by_brand", byBrand);
        out.put("by_store", byStore);
        return out;
    }

    private List<Map<String, Object>> groupAging(List<Map<String, Object>> stRows, List<String> keys,
                                                 List<String> buckets, int nLoaded) {
        Map<String, List<Map<String, Object>>> grp = new LinkedHashMap<>();
        Map<String, Map<String, Object>> kvMap = new LinkedHashMap<>();
        for (Map<String, Object> r : stRows) {
            StringBuilder kb = new StringBuilder();
            for (String k : keys) kb.append(str(r.get(k))).append("|");
            String gk = kb.toString();
            kvMap.computeIfAbsent(gk, x -> {
                Map<String, Object> m = new LinkedHashMap<>();
                for (String k : keys) m.put(k, str(r.get(k)));
                return m;
            });
            grp.computeIfAbsent(gk, x -> new ArrayList<>()).add(r);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : grp.entrySet()) {
            out.add(buildAgingGroupRow(e.getValue(), buckets, nLoaded, kvMap.get(e.getKey())));
        }
        out.sort((a, b) -> Double.compare(num(b.get("cost")), num(a.get("cost"))));
        return out;
    }

    private Map<String, Object> buildAgingGroupRow(List<Map<String, Object>> rows, List<String> buckets,
                                                   int nLoaded, Map<String, Object> prefix) {
        Map<String, Object> r = new LinkedHashMap<>(prefix);
        double eom = 0, cost = 0;
        Map<String, double[]> bSum = new HashMap<>();
        double[] nsCost = new double[nLoaded + 1];

        for (Map<String, Object> m : rows) {
            double q = num(m.get("eom_calc"));
            double c = num(m.get("eom_cost"));
            eom += q;
            cost += c;
            String b = str(m.get("_bucket"));
            double[] bv = bSum.computeIfAbsent(b, x -> new double[2]);
            bv[0] += q;
            bv[1] += c;
            int mns = ((Number) m.get("mns")).intValue();
            for (int k = 1; k <= nLoaded; k++) {
                if (mns >= k) nsCost[k] += c;
            }
        }
        r.put("eom", eom);
        r.put("cost", cost);
        for (String b : buckets) {
            double[] bv = bSum.getOrDefault(b, new double[2]);
            r.put("q_" + b, bv[0]);
            r.put("c_" + b, bv[1]);
        }
        for (int k = 1; k <= nLoaded; k++) {
            r.put("ns" + k, nsCost[k]);
        }
        return r;
    }

    private List<Map<String, Object>> buildLtDocs(List<Map<String, Object>> mvAll,
                                                  List<Map<String, Object>> pol,
                                                  Map<String, String> f) {
        if (pol == null || pol.isEmpty()) return null;
        Map<String, Map<String, String>> cmap = new HashMap<>();
        for (Map<String, Object> r : mvAll) {
            String cno = str(r.get("class_no"));
            if (!cno.isEmpty() && !cmap.containsKey(cno)) {
                cmap.put(cno, Map.of(
                        "class_name", str(r.get("class_name")),
                        "dept_name3", dept3(r),
                        "ctg_name", str(r.get("ctg_name"))
                ));
            }
        }
        List<Map<String, Object>> joined = new ArrayList<>();
        for (Map<String, Object> r : pol) {
            Map<String, String> cm = cmap.get(str(r.get("class_no")));
            if (cm == null || cm.get("class_name").isEmpty()) continue;
            LocalDate dd = parseDate(r.get("doc_date"));
            LocalDate pd = parseDate(r.get("post_date"));
            if (dd == null || pd == null) continue;
            long lag = ChronoUnit.DAYS.between(dd, pd);
            if (lag < 0 || lag > 120) continue;
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.putAll(cm);
            m.put("lag", (int) lag);
            m.put("_post_ld", pd);
            joined.add(m);
        }
        return filt(joined, f);
    }

    private Map<String, Object> buildLeadtime(List<Map<String, Object>> d) {
        if (d == null) return null;
        if (d.isEmpty()) return Map.of("docs", 0);

        LocalDate minPost = null, maxPost = null;
        Map<String, List<Map<String, Object>>> byBrandMap = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> byStoreMap = new LinkedHashMap<>();

        for (Map<String, Object> r : d) {
            LocalDate pd = (LocalDate) r.get("_post_ld");
            if (minPost == null || pd.isBefore(minPost)) minPost = pd;
            if (maxPost == null || pd.isAfter(maxPost)) maxPost = pd;
            byBrandMap.computeIfAbsent(str(r.get("class_name")), x -> new ArrayList<>()).add(r);
            byStoreMap.computeIfAbsent(str(r.get("store_no")), x -> new ArrayList<>()).add(r);
        }

        List<Map<String, Object>> byBrand = new ArrayList<>();
        for (var e : byBrandMap.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("class_name", e.getKey());
            m.putAll(ltSumm(e.getValue()));
            byBrand.add(m);
        }
        byBrand.sort((a, b) -> Integer.compare((int) b.get("n"), (int) a.get("n")));

        List<Map<String, Object>> byStore = new ArrayList<>();
        for (var e : byStoreMap.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("store_code", scode(e.getKey()));
            m.put("store_name", sname(e.getKey()));
            m.putAll(ltSumm(e.getValue()));
            byStore.add(m);
        }
        byStore.sort((a, b) -> Double.compare(num(b.get("med")), num(a.get("med"))));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("docs", d.size());
        out.put("from", minPost != null ? minPost.toString() : "");
        out.put("to", maxPost != null ? maxPost.toString() : "");
        out.put("overall", ltSumm(d));
        out.put("by_brand", byBrand);
        out.put("by_store", byStore);
        return out;
    }

    private Map<String, Object> ltSumm(List<Map<String, Object>> rows) {
        double[] lags = rows.stream().mapToDouble(r -> num(r.get("lag"))).sorted().toArray();
        double qty = rows.stream().mapToDouble(r -> num(r.get("qty"))).sum();
        int max = (int) lags[lags.length - 1];
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("n", rows.size());
        m.put("med", quantile(lags, 0.5));
        m.put("p75", quantile(lags, 0.75));
        m.put("max", max);
        m.put("qty", qty);
        return m;
    }

    private static double quantile(double[] sorted, double q) {
        if (sorted.length == 0) return 0;
        if (sorted.length == 1) return sorted[0];
        double pos = q * (sorted.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        return sorted[lo] + (pos - lo) * (sorted[hi] - sorted[lo]);
    }

    private Map<String, Object> buildRepl(List<Map<String, Object>> mv,
                                          List<Map<String, Object>> hist,
                                          Map<String, String> f,
                                          LocalDate cut,
                                          List<Map<String, Object>> ltDocs) {
        double cycle = numParam(f, "cycle", 2);
        double safety = numParam(f, "safety", 1);
        double over = numParam(f, "over", 12);

        List<String> loaded = hist.stream().map(r -> str(r.get("period"))).distinct().sorted().toList();
        int days = 0;
        for (String p : loaded) days += daysCovered(p, cut)[0];

        Map<String, Double> histSales = new HashMap<>();
        for (Map<String, Object> r : hist) {
            histSales.merge(str(r.get("store_no")) + "|" + str(r.get("sku_no")), num(r.get("sales")), (a, b) -> (a == null ? 0.0 : a) + (b == null ? 0.0 : b));
        }

        Map<String, double[]> ltMap = new HashMap<>();
        Double ltAllObj = null;
        if (ltDocs != null && !ltDocs.isEmpty()) {
            double[] allLags = ltDocs.stream().mapToDouble(r -> num(r.get("lag"))).sorted().toArray();
            ltAllObj = quantile(allLags, 0.5);
            Map<String, List<Map<String, Object>>> byCls = new HashMap<>();
            for (Map<String, Object> r : ltDocs) {
                byCls.computeIfAbsent(str(r.get("class_name")), x -> new ArrayList<>()).add(r);
            }
            for (var e : byCls.entrySet()) {
                double[] cl = e.getValue().stream().mapToDouble(r -> num(r.get("lag"))).sorted().toArray();
                ltMap.put(e.getKey(), new double[]{quantile(cl, 0.5), cl.length});
            }
        }
        double ltAll = ltAllObj != null ? ltAllObj : 7.0;
        String ltSrcAll = ltAllObj != null ? "median semua PO" : "default 7 hari (histori PO belum ada)";

        List<String> statusOrder = List.of("Kritis", "Perlu order", "Aman", "Overstock", "Baru masuk", "Tidak laku");
        List<Map<String, Object>> activeRows = new ArrayList<>();

        for (Map<String, Object> m : mv) {
            String k = str(m.get("store_no")) + "|" + str(m.get("sku_no"));
            double salesH = histSales.getOrDefault(k, 0.0);
            double wk = days > 0 ? (salesH / days * 7.0) : 0.0;
            double eom = num(m.get("eom_calc"));
            boolean active = num(m.get("bom")) > 0 || num(m.get("po")) > 0 || num(m.get("ist_in")) > 0 || num(m.get("sales")) > 0;
            if (!(eom > 0 || (wk > 0 && active))) continue;

            String cls = str(m.get("class_name"));
            double[] ltv = ltMap.get(cls);
            double ltDays = (ltv != null && ltv[1] >= 3) ? ltv[0] : ltAll;
            double ltW = ltDays / 7.0;
            Double woc = wk > 0 ? (eom / wk) : null;
            double tgt = ltW + cycle + safety;
            double qDead = num(m.get("q_dead"));
            double cost = num(m.get("unit_cost"));

            String status = "Aman";
            if (woc != null && woc > over) status = "Overstock";
            if (woc != null && woc < tgt) status = "Perlu order";
            if ((woc != null && woc < ltW) || (eom <= 0 && wk > 0)) status = "Kritis";
            if (wk <= 0 && eom > 0) status = "Tidak laku";
            if (wk <= 0 && eom > 0 && qDead <= 0) status = "Baru masuk";

            double eomPos = Math.max(0, eom);
            double orderQty = ("Kritis".equals(status) || "Perlu order".equals(status))
                    ? Math.max(0, Math.ceil(tgt * wk - eomPos)) : 0;
            double excessQty = 0;
            if ("Overstock".equals(status)) {
                excessQty = Math.max(0, Math.floor(eom - over * wk));
            } else if ("Tidak laku".equals(status)) {
                excessQty = Math.max(0, qDead > 0 ? qDead : eom);
            }

            Map<String, Object> d = new LinkedHashMap<>();
            d.put("status", status);
            d.put("store_code", str(m.get("store_code")));
            d.put("sku_no", str(m.get("sku_no")));
            d.put("sku_desc", str(m.get("sku_desc")));
            d.put("class_name", cls);
            d.put("dept_name3", str(m.get("dept_name3")));
            d.put("eom_calc", eom);
            d.put("eom_pos", eomPos);
            d.put("wk", wk);
            d.put("woc", woc);
            d.put("lt_days", ltDays);
            d.put("order_qty", orderQty);
            d.put("order_cost", orderQty * cost);
            d.put("excess_qty", excessQty);
            d.put("excess_cost", excessQty * cost);
            d.put("eom_cost", eomPos * cost);
            d.put("unit_cost", cost);
            activeRows.add(d);
        }

        List<Map<String, Object>> summary = new ArrayList<>();
        for (String st : statusOrder) {
            int cnt = 0;
            double sEom = 0, sEomCost = 0, sOrdQty = 0, sOrdCost = 0, sExcCost = 0, sExcQty = 0;
            for (Map<String, Object> d : activeRows) {
                if (!st.equals(d.get("status"))) continue;
                cnt++;
                sEom += num(d.get("eom_pos"));
                sEomCost += num(d.get("eom_cost"));
                sOrdQty += num(d.get("order_qty"));
                sOrdCost += num(d.get("order_cost"));
                sExcCost += num(d.get("excess_cost"));
                sExcQty += num(d.get("excess_qty"));
            }
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("status", st);
            sm.put("rows", cnt);
            sm.put("eom", sEom);
            sm.put("eom_cost", sEomCost);
            sm.put("order_qty", sOrdQty);
            sm.put("order_cost", sOrdCost);
            sm.put("excess_qty", sExcQty);
            sm.put("excess_cost", sExcCost);
            summary.add(sm);
        }

        Map<String, List<Map<String, Object>>> brandGrp = new LinkedHashMap<>();
        for (Map<String, Object> d : activeRows) {
            String k = str(d.get("dept_name3")) + "|" + str(d.get("class_name"));
            brandGrp.computeIfAbsent(k, x -> new ArrayList<>()).add(d);
        }
        List<Map<String, Object>> brands = new ArrayList<>();
        for (List<Map<String, Object>> g : brandGrp.values()) {
            Map<String, Object> first = g.get(0);
            String cls = str(first.get("class_name"));
            double[] ltv = ltMap.get(cls);
            double wk = 0, eom = 0, eomCost = 0, ordQty = 0, ordCost = 0, excCost = 0, excQty = 0;
            Map<String, Integer> stCounts = new HashMap<>();
            for (Map<String, Object> d : g) {
                wk += num(d.get("wk"));
                eom += num(d.get("eom_pos"));
                eomCost += num(d.get("eom_cost"));
                ordQty += num(d.get("order_qty"));
                ordCost += num(d.get("order_cost"));
                excCost += num(d.get("excess_cost"));
                excQty += num(d.get("excess_qty"));
                stCounts.merge(str(d.get("status")), 1, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b));
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("dept_name3", first.get("dept_name3"));
            r.put("class_name", cls);
            r.put("lt_days", num(first.get("lt_days")));
            r.put("lt_n", ltv != null ? (int) ltv[1] : 0);
            r.put("lt_src", (ltv != null && ltv[1] >= 3) ? "brand" : "rata-rata");
            r.put("wk", wk);
            r.put("eom", eom);
            r.put("woc", wk > 0 ? (eom / wk) : null);
            r.put("eom_cost", eomCost);
            r.put("order_qty", ordQty);
            r.put("order_cost", ordCost);
            r.put("excess_qty", excQty);
            r.put("excess_cost", excCost);
            for (String k : statusOrder) r.put("n_" + k, stCounts.getOrDefault(k, 0));
            brands.add(r);
        }
        brands.sort((a, b) -> Double.compare(num(b.get("eom_cost")), num(a.get("eom_cost"))));

        List<Map<String, Object>> detail = new ArrayList<>();
        for (String st : statusOrder) {
            boolean isOrd = "Kritis".equals(st) || "Perlu order".equals(st);
            List<Map<String, Object>> sub = new ArrayList<>();
            for (Map<String, Object> d : activeRows) {
                if (st.equals(d.get("status"))) sub.add(d);
            }
            sub.sort((a, b) -> isOrd
                    ? Double.compare(num(b.get("wk")), num(a.get("wk")))
                    : Double.compare(num(b.get("excess_cost")), num(a.get("excess_cost"))));
            for (int i = 0; i < Math.min(600, sub.size()); i++) {
                Map<String, Object> d = sub.get(i);
                Map<String, Object> dr = new LinkedHashMap<>();
                dr.put("status", d.get("status"));
                dr.put("store_code", d.get("store_code"));
                dr.put("sku_no", d.get("sku_no"));
                dr.put("sku_desc", d.get("sku_desc"));
                dr.put("class_name", d.get("class_name"));
                dr.put("eom_calc", d.get("eom_calc"));
                dr.put("wk", round2(num(d.get("wk"))));
                dr.put("woc", d.get("woc") != null ? round1(num(d.get("woc"))) : null);
                dr.put("lt_days", round1(num(d.get("lt_days"))));
                dr.put("order_qty", d.get("order_qty"));
                dr.put("order_cost", d.get("order_cost"));
                dr.put("excess_qty", d.get("excess_qty"));
                dr.put("excess_cost", d.get("excess_cost"));
                dr.put("unit_cost", d.get("unit_cost"));
                detail.add(dr);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("params", Map.of("cycle", cycle, "safety", safety, "over", over));
        out.put("periods", loaded);
        out.put("days", days);
        out.put("lt_default", ltAll);
        out.put("lt_src", ltSrcAll);
        out.put("has_lt", !ltMap.isEmpty());
        out.put("summary", summary);
        out.put("by_brand", brands);
        out.put("detail", detail);
        return out;
    }

    private Map<String, Object> buildWindow(UserStockState st,
                                            List<Map<String, Object>> mv,
                                            List<Map<String, Object>> hist,
                                            String period,
                                            String start,
                                            LocalDate asof,
                                            String ageMode,
                                            double thr) {
        Set<String> loadedSet = new TreeSet<>();
        for (Map<String, Object> r : hist) loadedSet.add(str(r.get("period")));

        List<String> cand = new ArrayList<>();
        List<Map<String, Object>> opts = new ArrayList<>();
        for (int i = 11; i >= 0; i--) {
            String p = StockDataService.periodAdd(period, -i);
            cand.add(p);
            opts.add(Map.of("v", p, "t", "Sejak " + plabel(p), "loaded", loadedSet.contains(p)));
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("options", opts);
        if (start == null || start.isEmpty() || start.compareTo(period) > 0) {
            return res;
        }

        List<String> missing = new ArrayList<>();
        int spanCount = 0;
        for (String p : cand) {
            if (p.compareTo(start) >= 0 && p.compareTo(period) <= 0) {
                spanCount++;
                if (!loadedSet.contains(p)) missing.add(p);
            }
        }
        if (!missing.isEmpty()) {
            res.put("need", start);
            res.put("need_label", plabel(start));
            res.put("need_months", spanCount);
            res.put("missing", missing);
            return res;
        }

        Map<String, Double> bomStartMap = new HashMap<>();
        Map<String, double[]> hwMap = new HashMap<>(); // [sales, po, ist_in, ist_out, do, wrt_off, stk_adj]
        for (Map<String, Object> r : hist) {
            String p = str(r.get("period"));
            String k = str(r.get("store_no")) + "|" + str(r.get("sku_no"));
            if (start.equals(p)) {
                bomStartMap.merge(k, num(r.get("bom")), (a, b) -> (a == null ? 0.0 : a) + (b == null ? 0.0 : b));
            }
            if (p.compareTo(start) >= 0 && p.compareTo(period) <= 0) {
                double[] hw = hwMap.computeIfAbsent(k, x -> new double[7]);
                hw[0] += num(r.get("sales"));
                hw[1] += num(r.get("po"));
                hw[2] += num(r.get("ist_in"));
                hw[3] += num(r.get("ist_out"));
                hw[4] += num(r.get("do"));
                hw[5] += num(r.get("wrt_off"));
                hw[6] += num(r.get("stk_adj"));
            }
        }

        LocalDate d0 = LocalDate.of(Integer.parseInt(start.substring(0, 4)), Integer.parseInt(start.substring(4, 6)), 1);
        int days = (int) ChronoUnit.DAYS.between(d0, asof) + 1;

        List<Map<String, Object>> dList = new ArrayList<>(mv.size());
        List<Map<String, Object>> fullNos = new ArrayList<>();

        int kpiOldRows = 0, kpiPoRows = 0;
        double kpiOldQ = 0, kpiInQ = 0, kpiInPo = 0, kpiPoCost = 0, kpiOldCost = 0, kpiNewCost = 0, kpiNewQ = 0, totCost = 0, totQ = 0;

        for (Map<String, Object> m : mv) {
            String sno = str(m.get("store_no"));
            String k = sno + "|" + str(m.get("sku_no"));
            double[] hw = hwMap.getOrDefault(k, new double[7]);
            double bomStart = bomStartMap.getOrDefault(k, 0.0);
            double salesWin = hw[0];
            double inPo = hw[1];
            double inIst = hw[2];
            double adj = hw[6];
            double inAdj = Math.max(0, adj);
            double inQ = inPo + inIst + inAdj;
            double outQ = hw[3] + hw[4] + hw[5] + Math.max(0, -adj);

            double eom = num(m.get("eom_calc"));
            double cost = num(m.get("unit_cost"));
            Integer disObj = (Integer) m.get("dis");
            boolean disGtThr = disObj != null && disObj > thr;

            LocalDate recvLast = (LocalDate) m.get("_recv_last");
            LocalDate poLast = (LocalDate) m.get("_po_last");
            if (poLast != null && (poLast.isBefore(d0) || inPo <= 0)) {
                poLast = null;
            }

            boolean nos = salesWin <= 0 && eom > 0;
            double bomQ = nos ? Math.max(0, Math.min(Math.max(0, bomStart), eom)) : 0;
            double aftQ = nos ? (eom - bomQ) : 0;
            boolean oldOk = (days >= thr) || disGtThr;
            boolean newOk = disGtThr;

            double oldQ, newQ;
            if ("all".equals(ageMode)) {
                oldQ = bomQ + aftQ;
                newQ = !newOk ? aftQ : 0;
            } else {
                oldQ = (oldOk ? bomQ : 0) + (newOk ? aftQ : 0);
                newQ = (!oldOk ? bomQ : 0) + (!newOk ? aftQ : 0);
            }

            double oldCost = oldQ * cost;
            double newCost = newQ * cost;
            double eomCost = Math.max(0, eom) * cost;

            double inQN = nos ? inQ : 0;
            double inPoN = nos ? inPo : 0;
            double inIstN = nos ? inIst : 0;
            double outQN = nos ? outQ : 0;
            double poCostN = inPoN * cost;
            int poRowsN = inPoN > 0 ? 1 : 0;

            if (oldQ > 0) kpiOldRows++;
            kpiOldQ += oldQ;
            kpiInQ += inQN;
            kpiInPo += inPoN;
            kpiPoCost += poCostN;
            kpiPoRows += poRowsN;
            kpiOldCost += oldCost;
            kpiNewCost += newCost;
            totCost += eomCost;
            kpiNewQ += newQ;
            totQ += Math.max(0, eom);

            Map<String, Object> d = new LinkedHashMap<>();
            d.put("store_no", sno);
            d.put("store_code", str(m.get("store_code")));
            d.put("sku_no", str(m.get("sku_no")));
            d.put("sku_desc", str(m.get("sku_desc")));
            d.put("class_name", str(m.get("class_name")));
            d.put("dept_name3", str(m.get("dept_name3")));
            d.put("bom_start", bomStart);
            d.put("in_po", inPo);
            d.put("in_ist", inIst);
            d.put("in_adj", inAdj);
            d.put("in_q", inQ);
            d.put("out_q", outQ);
            d.put("sales_win", salesWin);
            d.put("eom_calc", eom);
            d.put("old_q", oldQ);
            d.put("new_q", newQ);
            d.put("unit_cost", cost);
            d.put("old_cost", oldCost);
            d.put("new_cost", newCost);
            d.put("eom_cost", eomCost);
            d.put("eom_q", Math.max(0, eom));
            d.put("recd", recvLast != null ? recvLast.toString() : null);
            d.put("po_dt", poLast != null ? poLast.toString() : null);
            d.put("dis", disObj);
            d.put("in_q_n", inQN);
            d.put("in_po_n", inPoN);
            d.put("in_ist_n", inIstN);
            d.put("out_q_n", outQN);
            d.put("po_cost_n", poCostN);
            d.put("po_rows_n", poRowsN);

            dList.add(d);
            if (nos) fullNos.add(d);
        }

        fullNos.sort((a, b) -> {
            int c = Double.compare(num(b.get("old_cost")), num(a.get("old_cost")));
            return c != 0 ? c : Double.compare(num(b.get("new_cost")), num(a.get("new_cost")));
        });

        st.winFullNos = fullNos;
        st.winFullAll = dList;

        List<Map<String, Object>> det = new ArrayList<>();
        for (Map<String, Object> r : fullNos) {
            if (num(r.get("old_q")) > 0) {
                det.add(projectWinCols(r));
                if (det.size() >= 800) break;
            }
        }

        List<Map<String, Object>> byBrand = groupWindow(dList, List.of("dept_name3", "class_name"));
        List<Map<String, Object>> byStore = groupWindow(dList, List.of("store_no", "store_code"));
        for (Map<String, Object> r : byStore) {
            r.put("store_name", sname(str(r.get("store_no"))));
        }

        List<String> winPeriods = loadedSet.stream()
                .filter(p -> p.compareTo(start) >= 0 && p.compareTo(period) <= 0)
                .toList();

        Map<String, Object> winKpi = new LinkedHashMap<>();
        winKpi.put("old_rows", kpiOldRows);
        winKpi.put("old_q", kpiOldQ);
        winKpi.put("in_q", kpiInQ);
        winKpi.put("in_po", kpiInPo);
        winKpi.put("po_cost", kpiPoCost);
        winKpi.put("po_rows", kpiPoRows);
        winKpi.put("old_cost", kpiOldCost);
        winKpi.put("new_cost", kpiNewCost);
        winKpi.put("eom_cost", totCost);
        winKpi.put("new_q", kpiNewQ);
        winKpi.put("eom_q", totQ);
        winKpi.put("pct", totCost > 0 ? (kpiOldCost / totCost) : 0.0);

        res.put("start", start);
        res.put("start_label", plabel(start));
        res.put("asof", asof.toString());
        res.put("asof_label", asof.getDayOfMonth() + " " + BULAN[asof.getMonthValue() - 1] + " " + asof.getYear());
        res.put("days", days);
        res.put("periods", winPeriods);
        res.put("age_mode", ageMode);
        res.put("thr", thr);
        res.put("kpi", winKpi);
        res.put("by_brand", byBrand);
        res.put("by_store", byStore);
        res.put("detail", det);
        return res;
    }

    private Map<String, Object> projectWinCols(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String c : WIN_COLS) m.put(c, r.get(c));
        return m;
    }

    public List<Map<String, Object>> projectAllWinFull(UserStockState st) {
        if (st.winFullNos == null) return List.of();
        return st.winFullNos.stream().map(this::projectWinCols).toList();
    }

    private List<Map<String, Object>> groupWindow(List<Map<String, Object>> dList, List<String> keys) {
        Map<String, double[]> sums = new LinkedHashMap<>();
        Map<String, Map<String, Object>> kvMap = new LinkedHashMap<>();

        for (Map<String, Object> r : dList) {
            StringBuilder kb = new StringBuilder();
            for (String k : keys) kb.append(str(r.get(k))).append("|");
            String gk = kb.toString();
            kvMap.computeIfAbsent(gk, x -> {
                Map<String, Object> m = new LinkedHashMap<>();
                for (String k : keys) m.put(k, str(r.get(k)));
                return m;
            });
            double[] v = sums.computeIfAbsent(gk, x -> new double[12]);
            v[0] += num(r.get("eom_cost"));
            v[1] += num(r.get("old_cost"));
            v[2] += num(r.get("new_cost"));
            if (num(r.get("old_q")) > 0) v[3] += 1;
            v[4] += num(r.get("old_q"));
            v[5] += num(r.get("in_q_n"));
            v[6] += num(r.get("in_po_n"));
            v[7] += num(r.get("in_ist_n"));
            v[8] += num(r.get("out_q_n"));
            v[9] += num(r.get("po_cost_n"));
            v[10] += num(r.get("po_rows_n"));
            v[11] += num(r.get("eom_q"));
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : sums.entrySet()) {
            double[] v = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>(kvMap.get(e.getKey()));
            m.put("eom_cost", v[0]);
            m.put("old_cost", v[1]);
            m.put("new_cost", v[2]);
            m.put("old_rows", (int) v[3]);
            m.put("old_q", v[4]);
            m.put("in_q", v[5]);
            m.put("in_po", v[6]);
            m.put("in_ist", v[7]);
            m.put("out_q", v[8]);
            m.put("po_cost", v[9]);
            m.put("po_rows", (int) v[10]);
            m.put("eom_q", v[11]);
            m.put("pct", v[0] > 0 ? (v[1] / v[0]) : 0.0);
            out.add(m);
        }
        out.sort((a, b) -> Double.compare(num(b.get("old_cost")), num(a.get("old_cost"))));
        return out;
    }

    private Map<String, Object> buildFilterOptions(List<Map<String, Object>> mvAll, String period, Map<String, String> f) {
        List<Map<String, Object>> base = mvAll.stream().filter(r -> period.equals(str(r.get("period")))).toList();
        String fCtg = str(f.get("ctg_name"));
        String fDept = getDeptFilter(f);

        Set<String> depts = new TreeSet<>();
        Set<String> brands = new TreeSet<>();
        Set<String> storeNos = new HashSet<>();
        Set<String> periods = new TreeSet<>();

        for (Map<String, Object> r : mvAll) {
            String p = str(r.get("period"));
            if (!p.isEmpty()) periods.add(p);
        }

        for (Map<String, Object> r : base) {
            storeNos.add(str(r.get("store_no")));
            if (!fCtg.isEmpty() && !"ALL".equals(fCtg) && !fCtg.equals(str(r.get("ctg_name")))) continue;
            String d = dept3(r);
            if (!d.isEmpty()) depts.add(d);
            if (!fDept.isEmpty() && !"ALL".equals(fDept) && !fDept.equals(d)) continue;
            String b = str(r.get("class_name"));
            if (!b.isEmpty()) brands.add(b);
        }

        List<Map<String, String>> storeOpts = storeNos.stream()
                .filter(s -> !s.isEmpty())
                .sorted(Comparator.comparing(AnalyticsService::scode))
                .map(s -> {
                    String sn = sname(s);
                    String label = sn.isEmpty() ? scode(s) : (scode(s) + " · " + sn);
                    return Map.of("v", s, "t", label);
                })
                .toList();

        Map<String, Object> opts = new LinkedHashMap<>();
        opts.put("ctg_name", List.of(category));
        opts.put("dept_name3", depts);
        opts.put("class_name", brands);
        opts.put("store_no", storeOpts);
        opts.put("periods", periods);
        return opts;
    }

    private Map<String, Object> backfillMeta(UserStockState st) {
        Map<String, Object> meta = new LinkedHashMap<>(st.meta != null ? st.meta : Map.of());
        if (!meta.containsKey("refreshed_at")) {
            String r = str(meta.get("refreshed"));
            meta.put("refreshed_at", r.length() >= 16 ? r.substring(0, 16).replace('T', ' ') : r);
        }
        if (!meta.containsKey("periods") && st.mv != null) {
            TreeSet<String> ps = new TreeSet<>();
            for (Map<String, Object> r : st.mv) {
                String p = str(r.get("period"));
                if (!p.isEmpty()) ps.add(p);
            }
            meta.put("periods", String.join(",", ps));
            if (!meta.containsKey("period") && !ps.isEmpty()) meta.put("period", ps.last());
        }
        if ((!meta.containsKey("dt_from") || !meta.containsKey("dt_to")) && st.dt != null) {
            String dMin = "", dMax = "";
            for (Map<String, Object> r : st.dt) {
                String u = StockDataService.normDate(r.get("update_dte"));
                if (u != null) {
                    if (dMin.isEmpty() || u.compareTo(dMin) < 0) dMin = u;
                    if (dMax.isEmpty() || u.compareTo(dMax) > 0) dMax = u;
                }
            }
            meta.putIfAbsent("dt_from", dMin);
            meta.putIfAbsent("dt_to", dMax);
        }
        return meta;
    }

    private String latestPeriod(List<Map<String, Object>> mv) {
        return mv.stream().map(r -> str(r.get("period"))).max((a, b) -> (a == null ? "" : a).compareTo(b == null ? "" : b)).orElse("202612");
    }

    private static class PoAgg {
        final String docNo, brand, store, user;
        LocalDate doc, post;
        double qty = 0;

        PoAgg(String docNo, String brand, String store, String user, LocalDate doc, LocalDate post) {
            this.docNo = docNo;
            this.brand = brand;
            this.store = store;
            this.user = user;
            this.doc = doc;
            this.post = post;
        }
    }

    private static class UserManualAgg {
        final String user;
        final Set<String> stores = new TreeSet<>();
        double qty = 0;
        int lines = 0;

        UserManualAgg(String user) {
            this.user = user;
        }
    }

    private static LocalDate maxDate(LocalDate a, LocalDate b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate parseDate(Object o) {
        String s = StockDataService.normDate(o);
        if (s == null) return null;
        try {
            return LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String zfill2(String s) {
        if (s.isEmpty()) return "";
        return s.length() == 1 ? ("0" + s) : s;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double numParam(Map<String, String> f, String k, double dflt) {
        String v = str(f.get(k));
        if (v.isEmpty()) return dflt;
        try {
            return Math.max(0.0, Double.parseDouble(v));
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static double num(Object o) {
        if (o == null) return 0.0;
        if (o instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(o.toString().trim());
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }
}
