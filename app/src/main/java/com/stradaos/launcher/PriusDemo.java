package com.stradaos.launcher;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Simulated Prius: replays a real drive (assets/obd/prius.txt) as raw ELM327 replies, in a loop. After
 * each drive the car is «off» for 40 s, to see the trip summary.
 * Each line: ms, battery reply (1F9A), motor reply (10A1), km/h, engine rpm x4, charge; the last three as hex bytes.
 */
class PriusDemo extends Elm.Demo {
    private final List<String[]> rows = new ArrayList<String[]>();
    private final long length;
    private int row;

    PriusDemo(InputStream in) throws java.io.IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "US-ASCII"));
        try {
            String l;
            while ((l = r.readLine()) != null) if (!l.startsWith("#")) rows.add(l.split(","));
        } finally { r.close(); }
        length = ms(rows.size() - 1) + 500;
    }

    private long ms(int i) { return Long.parseLong(rows.get(i)[0]); }

    private static final long OFF_MS = 40000;

    private String[] now() {
        long t = (System.currentTimeMillis() - t0) % (length + OFF_MS);
        if (ms(row) > t) row = 0;
        while (row + 1 < rows.size() && ms(row + 1) <= t) row++;
        return rows.get(row);
    }

    /** The simulated car has one stored fault in the climate computer, to see how a fault looks. */
    private String other(String req, String q) {
        try { Thread.sleep(200); } catch (InterruptedException ignored) { }
        if (q.startsWith("22182E")) {
            StringBuilder b = new StringBuilder("62182E");
            for (int i = 0; i < 72; i++) b.append(String.format(Locale.US, "%04X", 0xC0E0 + (i * 37 + i * i * 11) % 96 - (i == 41 ? 260 : 0)));
            return frames(b.toString());
        }
        long s = System.currentTimeMillis() / 1000 % 60;                          // off, small lights and headlights, 20 s each
        if (q.equals("40221073")) return s >= 40 ? "62107301" : "62107300";
        if (q.equals("41221013")) return s >= 20 ? "6210130101" : "6210130100";
        if (q.startsWith("221738")) return "6217383E";
        if (q.startsWith("221001") && "7C4".equals(req)) return "6210010941";
        if (q.equals("2A222021")) return frames("6220210102030400");
        if (q.equals("2A221005")) return frames("62100500A900AA008800A70000");
        if (q.equals("2A221004")) return frames("6210044645454400");
        if (q.startsWith("221022")) return "6210220EF1";
        if (q.startsWith("2210A2")) return frames("6210A2020E9D0F9600C4F20202300F9C00C8FD0203730FAA00CC2C");
        if (q.startsWith("221D3E")) return frames("621D3E13D413D213D613D013D413D313D513D1");
        if (q.startsWith("19")) return "7C4".equals(req) ? "5902FF9A111208" : "780".equals(req) ? "NODATA" : "7B0".equals(req) ? "7F1911" : "5902FF";
        return "NODATA";
    }

    @Override String answer(String c) {
        if (!c.startsWith("AT") && (System.currentTimeMillis() - t0) % (length + OFF_MS) > length) return "NODATA";
        if (c.indexOf('/') > 0) return other(c.substring(0, 3), c.substring(4));
        if (c.startsWith("22") && c.length() >= 6) {
            try { Thread.sleep(75); } catch (InterruptedException ignored) { }     // as slow as the real scanner
            String id = c.substring(2, 6);
            int col = "1F9A".equals(id) ? 1 : "10A1".equals(id) ? 2 : "1F0D".equals(id) ? 3 : "1F0C".equals(id) ? 4 : "1F5B".equals(id) ? 5 : 0;
            if ("1829".equals(id) || "182A".equals(id)) return "62" + id + ("1829".equals(id) ? "4A00" : "4900");
            if ("15F7".equals(id)) return "6215F78313";
            if ("1F05".equals(id)) return "621F0578";
            if ("10A5".equals(id) || "10A8".equals(id)) return "62" + id + ("10A5".equals(id) ? "555560" : "4C4C50");
            if ("10B2".equals(id) || "10A7".equals(id)) return "62" + id + ("10B2".equals(id) ? "48" : "4B4A");
            if ("111C".equals(id)) return "62111C14";
            if ("1F46".equals(id)) return "621F463E";
            if ("106C".equals(id)) return "62106C80807F";
            if ("10B0".equals(id)) return "6210B0021C0412";
            if ("106E".equals(id)) return "62106E0C";
            return col == 0 ? "7F2231" : frames("62" + id + now()[col]);
        }
        if (c.equals("ATRV")) return "13.9V";
        if (c.equals("0100")) return "410098188000";      // load, coolant, rpm, speed, throttle; no more blocks
        if (c.equals("0101")) return "410100076500";
        if (c.equals("0104")) return "410400";
        if (c.equals("0105")) return "410578";             // 80 °C
        if (c.equals("0111")) return "411128";
        if (c.equals("03")) return "4300";
        if (c.equals("07")) return "4700";
        return super.answer(c);
    }

    /** As the ELM327 prints it: up to 7 bytes in one line, longer in numbered frames. */
    private static String frames(String hex) {
        int n = hex.length() / 2;
        if (n <= 7) return hex;
        StringBuilder b = new StringBuilder(String.format(Locale.US, "%03X\r0:%s", n, hex.substring(0, 12)));
        for (int i = 12, k = 1; i < hex.length(); i += 14, k++)
            b.append('\r').append(Integer.toHexString(k & 0xF).toUpperCase(Locale.US)).append(':').append(hex.substring(i, Math.min(hex.length(), i + 14)));
        return b.toString();
    }
}
