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

    static void clearArea(Context c, String orient) {
        sp(c).edit().remove("area_" + orient).apply();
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

    // ---- Gravação de tela ----
    static boolean recAreaMode(Context c) { return sp(c).getBoolean("rec_area", false); }
    static void setRecAreaMode(Context c, boolean v) { sp(c).edit().putBoolean("rec_area", v).apply(); }

    /** 0 = sem áudio, 1 = áudio interno, 2 = microfone, 3 = interno + microfone. */
    static int recAudioMode(Context c) { return sp(c).getInt("rec_audio_mode", 1); }
    static void setRecAudioMode(Context c, int v) { sp(c).edit().putInt("rec_audio_mode", v).apply(); }

    /** Volume em porcentagem (0 a 200) do áudio interno e do microfone. */
    static int recVolInt(Context c) { return sp(c).getInt("rec_vol_int", 100); }
    static void setRecVolInt(Context c, int v) { sp(c).edit().putInt("rec_vol_int", v).apply(); }
    static int recVolMic(Context c) { return sp(c).getInt("rec_vol_mic", 100); }
    static void setRecVolMic(Context c, int v) { sp(c).edit().putInt("rec_vol_mic", v).apply(); }

    static boolean floatBtn(Context c) { return sp(c).getBoolean("float", true); }
    static void setFloatBtn(Context c, boolean v) { sp(c).edit().putBoolean("float", v).apply(); }

    static boolean recFloatBtn(Context c) { return sp(c).getBoolean("rec_float", true); }
    static void setRecFloatBtn(Context c, boolean v) { sp(c).edit().putBoolean("rec_float", v).apply(); }

    static boolean recVolKey(Context c) { return sp(c).getBoolean("rec_vol", true); }
    static void setRecVolKey(Context c, boolean v) { sp(c).edit().putBoolean("rec_vol", v).apply(); }

    static boolean volKey(Context c) { return sp(c).getBoolean("vol", true); }
    static void setVolKey(Context c, boolean v) { sp(c).edit().putBoolean("vol", v).apply(); }
}
