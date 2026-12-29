package app.myfoodhub;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The saved data: one file inside the app. */
final class Store {
    /** One at a time, for the page and the backup alike. Reading in the middle of a save would make Android drop that save. */
    private static final Object ONE = new Object();
    private final AtomicFile state;
    private final File old;

    Store(Context c) {
        File data = new File(c.getFilesDir(), "data");
        data.mkdirs();
        state = new AtomicFile(new File(data, "state.json"));
        old = c.getFilesDir();
    }

    String load() {
        synchronized (ONE) {
            try {
                return new String(state.readFully(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return null;
            }
        }
    }

    boolean save(String s) {
        synchronized (ONE) {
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
    }

    /** The saved file could not be read. Keep it, so nothing is lost. */
    void broken() {
        synchronized (ONE) {
            state.getBaseFile().renameTo(new File(old, "state-" + System.currentTimeMillis() + ".json"));
        }
    }
}
