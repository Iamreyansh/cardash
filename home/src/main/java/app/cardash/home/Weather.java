package app.cardash.home;

import android.content.Context;
import java.io.IOException;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Weather and air quality from Open-Meteo, which is free and needs no account. Only a position rounded to about 1 km is sent. Based on Car Home (MIT). */
final class Weather {
    int aqi;
    /** India has its own air quality scale; everywhere else uses the US one. */
    boolean india;
    double temp;
    Logic.Sky sky;
    long at;
    /** The next hours: time, icon, temperature, rain chance. */
    String[][] hours = {};

    static Weather saved(Context c) {
        try { return parse(new JSONObject(Store.prefs(c).getString("weather", ""))); } catch (JSONException | RuntimeException e) { return null; }
    }

    /** Never call on the main thread. Null when offline. */
    static Weather fetch(Context c, double lat, double lon) {
        String at = String.format(Locale.ROOT, "latitude=%.2f&longitude=%.2f", lat, lon) + "&timezone=auto";
        try {
            JSONObject both = new JSONObject();
            both.put("sky", new JSONObject(text(c, "https://api.open-meteo.com/v1/forecast?" + at
                + "&current=temperature_2m,weather_code,visibility,wind_gusts_10m,is_day&minutely_15=precipitation,weather_code&forecast_minutely_15=12"
                + "&hourly=temperature_2m,weather_code,precipitation_probability,is_day&forecast_hours=7")));
            try {
                both.put("air", new JSONObject(text(c, "https://air-quality-api.open-meteo.com/v1/air-quality?" + at + "&current=us_aqi&hourly=pm2_5,pm10&past_hours=24&forecast_hours=1")));
            } catch (IOException e) { /* Weather is still worth showing. */ }
            both.put("at", Store.now());
            Weather w = parse(both);
            Store.prefs(c).edit().putString("weather", both.toString()).apply();
            return w;
        } catch (IOException | JSONException | RuntimeException e) {
            return null;
        }
    }

    private static String text(Context c, String url) throws IOException { return new String(Net.get(c, url), "UTF-8"); }

    private static Weather parse(JSONObject both) throws JSONException {
        Weather w = new Weather();
        JSONObject f = both.getJSONObject("sky"), now = f.getJSONObject("current"), quarter = f.getJSONObject("minutely_15");
        w.at = both.getLong("at");
        w.temp = now.getDouble("temperature_2m");
        // The list starts on the hour; keep from the quarter that is ending now.
        JSONArray times = quarter.getJSONArray("time");
        int from = 0;
        while (from < times.length() - 1 && times.getString(from).compareTo(now.getString("time")) < 0) from++;
        double[] rain = tail(quarter.getJSONArray("precipitation"), from, 0), raw = tail(quarter.getJSONArray("weather_code"), from, 0);
        int[] codes = new int[raw.length];
        for (int i = 0; i < raw.length; i++) codes[i] = (int) raw[i];
        w.sky = Logic.sky(w.temp, now.optInt("weather_code"), now.optDouble("visibility"), now.optDouble("wind_gusts_10m", 0), now.optInt("is_day", 1) == 1, rain, codes);
        String zone = f.optString("timezone", "UTC");
        w.india = zone.equals("Asia/Kolkata") || zone.equals("Asia/Calcutta");
        JSONObject air = both.optJSONObject("air");
        if (air != null && !w.india) {
            w.aqi = (int) Math.round(air.getJSONObject("current").optDouble("us_aqi", 0));
        } else if (air != null) {
            JSONArray fine = air.getJSONObject("hourly").getJSONArray("pm2_5"), coarse = air.getJSONObject("hourly").getJSONArray("pm10");
            w.aqi = Logic.aqi(tail(fine, Math.max(0, fine.length() - 24), Double.NaN), tail(coarse, Math.max(0, coarse.length() - 24), Double.NaN));
        }
        JSONObject h = f.optJSONObject("hourly");
        if (h == null) return w;
        JSONArray t = h.getJSONArray("time");
        w.hours = new String[Math.max(0, Math.min(6, t.length() - 1))][];
        for (int i = 0; i < w.hours.length; i++) {
            int k = i + 1, rainy = h.getJSONArray("precipitation_probability").optInt(k);
            w.hours[i] = new String[] {Logic.hour(Integer.parseInt(t.getString(k).substring(11, 13))), Logic.icon(h.getJSONArray("weather_code").optInt(k), h.getJSONArray("is_day").optInt(k, 1) == 1),
                Logic.deg(h.getJSONArray("temperature_2m").optDouble(k, w.temp)), rainy >= 10 ? rainy + "% rain" : "Dry"};
        }
        return w;
    }

    private static double[] tail(JSONArray a, int from, double missing) {
        double[] out = new double[a.length() - from];
        for (int i = 0; i < out.length; i++) out[i] = a.isNull(from + i) ? missing : a.optDouble(from + i, missing);
        return out;
    }
}
