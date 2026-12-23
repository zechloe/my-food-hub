package app.myfoodhub;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The saved data: one file inside the app. */
final class Store {
    private final AtomicFile state;
    private final File old;

    Store(Context c) {
        File data = new File(c.getFilesDir(), "data");
        data.mkdirs();
        state = new AtomicFile(new File(data, "state.json"));
        old = c.getFilesDir();
    }

    synchronized String load() {
        try {
            return new String(state.readFully(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    synchronized boolean save(String s) {
        FileOutputStream o = null;
        try {
            o = state.startWrite();
            o.write(s.getBytes(StandardCharsets.UTF_8));
            state.finishWrite(o);
            return true;
        } catch (IOException e) {
            if (o != null) state.failWrite(o);
            return false;
        }
    }

    /** The saved file could not be read. Keep it, so nothing is lost. */
    synchronized void broken() {
        state.getBaseFile().renameTo(new File(old, "state-" + System.currentTimeMillis() + ".json"));
    }
}
