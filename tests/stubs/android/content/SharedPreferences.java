package android.content;

public interface SharedPreferences {
    boolean contains(String key);

    Editor edit();

    boolean getBoolean(String key, boolean fallback);

    int getInt(String key, int fallback);

    String getString(String key, String fallback);

    void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener);

    interface OnSharedPreferenceChangeListener {
        void onSharedPreferenceChanged(SharedPreferences preferences, String key);
    }

    interface Editor {
        Editor putString(String key, String value);

        Editor putBoolean(String key, boolean value);

        Editor remove(String key);

        void apply();
    }
}
