package br.screenshot.app;

import android.content.Context;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Registro interno DESATIVADO: log() não grava nada.
 * Mantido apenas para que o restante do código continue igual; para reativar o
 * relatório, basta voltar a gravar aqui e recolocar a seção "Diagnóstico" nas telas.
 */
final class Diag {
    private Diag() {}

    static void log(Context c, String msg) { }

    static String get(Context c) {
        return "";
    }

    /** Apaga o que ficou gravado por versões anteriores. */
    static void clear(Context c) {
        try {
            c.getApplicationContext().getSharedPreferences("diag", Context.MODE_PRIVATE).edit().clear().apply();
        } catch (Throwable ignored) { }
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
