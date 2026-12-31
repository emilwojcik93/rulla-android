package android.content;

/** Only what CarServer, Cars and CarSettings use. */
public class Context {
    public static final int MODE_PRIVATE = 0;
    private final java.util.Map<String, String> values = new java.util.HashMap<>();

    private final java.util.List<SharedPreferences.OnSharedPreferenceChangeListener> listeners = new java.util.ArrayList<>();

    public java.io.File getNoBackupFilesDir() {
        return new java.io.File(System.getProperty("java.io.tmpdir"));
    }

    public java.io.File getExternalFilesDir(String type) {
        return null;
    }

    public String getString(int id) {
        return "Car";
    }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return new SharedPreferences() {
            public boolean contains(String key) {
                return values.containsKey(key);
            }

            public boolean getBoolean(String key, boolean fallback) {
                return Boolean.parseBoolean(values.getOrDefault(key, String.valueOf(fallback)));
            }

            public int getInt(String key, int fallback) {
                return fallback;
            }

            public String getString(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }

            public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
                listeners.add(listener);
            }

            public Editor edit() {
                return new Editor() {
                    public Editor putString(String key, String value) {
                        values.put(key, value);
                        return this;
                    }

                    public Editor putBoolean(String key, boolean value) {
                        values.put(key, String.valueOf(value));
                        for (SharedPreferences.OnSharedPreferenceChangeListener l : listeners) {
                            l.onSharedPreferenceChanged(null, key);
                        }
                        return this;
                    }

                    public Editor remove(String key) {
                        values.remove(key);
                        return this;
                    }

                    public void apply() {
                    }
                };
            }
        };
    }
}
