package com.stradaos.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The car's other computers and their stored faults (service 19 02, read only). The addresses are the usual ones of a
 * Toyota (request; the reply comes from request + 8). No Android here, so it can be tested on a PC.
 */
final class Ecus {
    static final int WAIT = 0, NO_REPLY = 1, REFUSED = 2, OK = 3;

    static final class Fault {
        String code;        // «P0A80»
        String type;        // failure type byte, «1A»
        int status;         // ISO 14229: 1 = failing now, 4 = pending, 8 = confirmed
    }

    static final class Ecu {
        final String req, name;
        volatile int state = WAIT;
        volatile List<Fault> faults = new ArrayList<Fault>();
        Ecu(String req, String name) { this.req = req; this.name = name; }
    }

    static final Ecu[] ALL = {new Ecu("7D2", "Sistema híbrido"), new Ecu("747", "Batería híbrida"), new Ecu("7B0", "Frenos y ABS"),
        new Ecu("7A1", "Dirección asistida"), new Ecu("780", "Airbag"), new Ecu("7C0", "Tablero de instrumentos"), new Ecu("7C4", "Climatizador")};

    /** Clock time when the last full scan ended; 0 = never. */
    static volatile long at;
    static volatile boolean scanning;

    static int answered() { int n = 0; for (Ecu e : ALL) if (e.state == OK) n++; return n; }

    static void read(Ecu e, String resp) {
        byte[] b = Hybrid.frames(resp, "5902");
        List<Fault> out = new ArrayList<Fault>();
        if (b == null) {
            e.faults = out;
            e.state = resp.contains("7F19") ? REFUSED : NO_REPLY;
            return;
        }
        for (int i = 1; i + 4 <= b.length; i += 4) {        // byte 0 = which status bits this computer uses
            int v = (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
            Fault f = new Fault();
            f.status = b[i + 3] & 0xFF;
            if (v == 0 || (f.status & 0x0D) == 0) continue;
            f.code = "PCBU".charAt(v >> 14) + String.format(Locale.US, "%04X", v & 0x3FFF);
            f.type = String.format(Locale.US, "%02X", b[i + 2] & 0xFF);
            out.add(f);
        }
        e.faults = out;
        e.state = OK;
    }

    static int count() { int n = 0; for (Ecu e : ALL) n += e.faults.size(); return n; }

    static void clear() { for (Ecu e : ALL) { e.state = WAIT; e.faults = new ArrayList<Fault>(); } at = 0; }
}
