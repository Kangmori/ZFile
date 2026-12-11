package com.zfile.app.shell;

import com.zfile.app.App;

public final class SuShell extends Shell {

    @Override
    public String id() {
        return "root";
    }

    @Override
    public boolean probe() {
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            Result r = drainProcess(p);
            boolean ok = r.code == 0 && r.output.contains("uid=0");
            App.diag("su probe: " + r);
            return ok;
        } catch (Throwable t) {
            App.diag("su probe failed: " + t);
            return false;
        }
    }

    @Override
    public Result exec(String command) {
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"su"});
            return drain(p, command);
        } catch (Throwable t) {
            return new Result(-1, String.valueOf(t));
        }
    }
}
