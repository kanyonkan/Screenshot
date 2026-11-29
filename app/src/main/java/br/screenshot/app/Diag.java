package br.screenshot.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Relatório de diagnóstico guardado no aparelho e exibido na tela do app. */
final class Diag {
    private Diag() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("diag", Context.MODE_PRIVATE);
    }

    static synchronized void log(Context c, String msg) {
        try {
            String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " " + msg + "\n";
            String s = sp(c).getString("log", "") + line;
            if (s.length() > 6000) s = s.substring(s.length() - 6000);
            sp(c).edit().putString("log", s).commit();
        } catch (Throwable ignored) { }
    }

    static String get(Context c) {
        String s = sp(c).getString("log", "");
        return s.isEmpty() ? "(relatório vazio)" : s;
    }

    static void clear(Context c) {
        sp(c).edit().remove("log").commit();
    }

    static String stack(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        String[] lines = sw.toString().split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(lines.length, 7); i++) sb.append(lines[i].trim()).append(" | ");
        return sb.toString();
    }
}
