package br.screenshot.app;

import android.app.Application;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // remove o relatório antigo que versões anteriores deixaram gravado
        Diag.clear(this);
    }
}
