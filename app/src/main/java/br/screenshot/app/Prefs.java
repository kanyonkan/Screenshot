package br.screenshot.app;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    static boolean areaMode(Context c) { return sp(c).getBoolean("area", false); }
    static void setAreaMode(Context c, boolean v) { sp(c).edit().putBoolean("area", v).apply(); }

    /** Área salva (frações 0..1 da tela: esq, topo, dir, base) por orientação: "p" ou "l". */
    static float[] getArea(Context c, String orient) {
        String s = sp(c).getString("area_" + orient, null);
        if (s == null) return null;
        try {
            String[] p = s.split(",");
            return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]),
                    Float.parseFloat(p[2]), Float.parseFloat(p[3])};
        } catch (Exception e) {
            return null;
        }
    }

    static void setArea(Context c, String orient, float[] a) {
        sp(c).edit().putString("area_" + orient, a[0] + "," + a[1] + "," + a[2] + "," + a[3]).apply();
    }

    /** Descarta áreas salvas por versões antigas (podiam estar incorretas). */
    static void migrate(Context c) {
        SharedPreferences s = sp(c);
        if (s.getInt("ver", 0) < 3) {
            s.edit().remove("area_p").remove("area_l").putInt("ver", 3).apply();
        }
    }

    static void clearAreas(Context c) {
        sp(c).edit().remove("area_p").remove("area_l").apply();
    }

    static boolean floatBtn(Context c) { return sp(c).getBoolean("float", true); }
    static void setFloatBtn(Context c, boolean v) { sp(c).edit().putBoolean("float", v).apply(); }

    static boolean volKey(Context c) { return sp(c).getBoolean("vol", true); }
    static void setVolKey(Context c, boolean v) { sp(c).edit().putBoolean("vol", v).apply(); }
}
