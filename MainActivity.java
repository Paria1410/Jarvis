package com.example.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String[] MODELS = {"gemini-3.5-flash-lite", "gemini-3.1-flash-lite"};
    private static final int SPEECH = 1;

    private LinearLayout messages;
    private ScrollView scroll;
    private EditText input;
    private TextToSpeech tts;
    private SharedPreferences prefs;
    private final JSONArray history = new JSONArray();
    private String pendingName;
    private boolean busy;
    private final ArrayDeque<String> waiting = new ArrayDeque<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) setMaleVoice();
        });

        getWindow().setStatusBarColor(Color.parseColor("#0F0C29"));
        getWindow().setNavigationBarColor(Color.parseColor("#24243E"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(12));
        root.setBackground(gradient(GradientDrawable.Orientation.TOP_BOTTOM, 0, "#0F0C29", "#302B63", "#24243E"));

        TextView title = new TextView(this);
        title.setText("J.A.R.V.I.S");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.2f);
        title.setGravity(Gravity.CENTER);
        title.setTextColor(Color.parseColor("#00E5FF"));
        title.setShadowLayer(24, 0, 0, Color.parseColor("#00E5FF"));
        title.setPadding(0, 0, 0, dp(12));
        title.setOnClickListener(v -> nextVoice());
        root.addView(title);

        messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(this);
        scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        input = new EditText(this);
        input.setHint("Type a message");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#B0B0D0"));
        input.setPadding(dp(20), dp(14), dp(20), dp(14));
        GradientDrawable box = new GradientDrawable();
        box.setColor(Color.parseColor("#33FFFFFF"));
        box.setCornerRadius(dp(28));
        box.setStroke(dp(1), Color.parseColor("#00E5FF"));
        input.setBackground(box);
        LinearLayout.LayoutParams inputSize = new LinearLayout.LayoutParams(-1, -2);
        inputSize.setMargins(0, dp(8), 0, dp(10));
        root.addView(input, inputSize);

        LinearLayout buttons = new LinearLayout(this);
        addButton(buttons, "\u27A4 Send", "#00C6FF", "#0072FF", () -> {
            String text = input.getText().toString().trim();
            if (!text.isEmpty()) {
                input.setText("");
                handle(text);
            }
        });
        addButton(buttons, "\uD83C\uDFA4 Speak", "#F953C6", "#B91D73", this::listen);
        addButton(buttons, "\uD83D\uDD11 Key", "#F7971E", "#F2663B", this::askKey);
        root.addView(buttons);
        setContentView(root);

        show("Jarvis", "Ready. Try: open YouTube, call Mom, set alarm for 6:30 am, or ask me anything.");
    }

    // Android does not say which voices are male, so try known Google male voice names first.
    private void setMaleVoice() {
        tts.setLanguage(Locale.UK);
        tts.setPitch(1.0f);
        String saved = prefs.getString("voice", "");
        String[] male = {saved, "en-gb-x-rjs-local", "en-gb-x-gbd-local",
                "en-us-x-iom-local", "en-us-x-tpd-local", "en-in-x-ene-local"};
        for (String name : male) {
            for (Voice v : voices()) {
                if (v.getName().equals(name)) {
                    tts.setVoice(v);
                    return;
                }
            }
        }
        tts.setPitch(0.75f);
    }

    private List<Voice> voices() {
        List<Voice> list = new ArrayList<>();
        try {
            for (Voice v : tts.getVoices()) {
                if (v.getLocale().getLanguage().equals("en") && !v.isNetworkConnectionRequired()) list.add(v);
            }
        } catch (Exception e) {
            // Some speech engines cannot list their voices.
        }
        list.sort((a, b) -> a.getName().compareTo(b.getName()));
        return list;
    }

    private void nextVoice() {
        List<Voice> list = voices();
        if (list.isEmpty()) {
            say("No other voices were found on this phone.");
            return;
        }
        int next = 0;
        Voice current = tts.getVoice();
        for (int i = 0; current != null && i < list.size(); i++) {
            if (list.get(i).getName().equals(current.getName())) next = (i + 1) % list.size();
        }
        tts.setVoice(list.get(next));
        tts.setPitch(1.0f);
        prefs.edit().putString("voice", list.get(next).getName()).apply();
        say("Voice " + (next + 1) + " of " + list.size() + ". Hello, I am Jarvis.");
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable gradient(GradientDrawable.Orientation way, int radius, String... colors) {
        int[] values = new int[colors.length];
        for (int i = 0; i < colors.length; i++) values[i] = Color.parseColor(colors[i]);
        GradientDrawable d = new GradientDrawable(way, values);
        d.setCornerRadius(radius);
        return d;
    }

    private void addButton(LinearLayout row, String label, String from, String to, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(gradient(GradientDrawable.Orientation.LEFT_RIGHT, dp(26), from, to));
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(52), 1);
        size.setMargins(dp(4), 0, dp(4), 0);
        row.addView(b, size);
    }

    private void show(String who, String text) {
        boolean mine = who.equals("You");
        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(17);
        bubble.setTextColor(Color.WHITE);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(16), dp(12), dp(16), dp(12));
        bubble.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
        bubble.setBackground(mine
                ? gradient(GradientDrawable.Orientation.LEFT_RIGHT, dp(20), "#8E2DE2", "#4A00E0")
                : gradient(GradientDrawable.Orientation.LEFT_RIGHT, dp(20), "#11998E", "#1D7874"));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.gravity = mine ? Gravity.END : Gravity.START;
        size.setMargins(0, dp(6), 0, dp(6));
        messages.addView(bubble, size);
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void say(String text) {
        show("Jarvis", text);
        tts.speak(text.replace("*", ""), TextToSpeech.QUEUE_FLUSH, null, "reply");
    }

    private void askKey() {
        EditText box = new EditText(this);
        box.setHint("Paste your Gemini API key");
        new AlertDialog.Builder(this)
                .setTitle("API key")
                .setView(box)
                .setPositiveButton("Save", (d, w) ->
                        prefs.edit().putString("key", box.getText().toString().trim()).apply())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void listen() {
        tts.stop();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        try {
            startActivityForResult(i, SPEECH);
        } catch (Exception e) {
            say("Speech input is not available on this phone.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SPEECH && result == RESULT_OK && data != null) {
            ArrayList<String> words = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (words != null && !words.isEmpty()) handle(words.get(0));
        }
    }

    private void handle(String text) {
        show("You", text);
        String t = text.toLowerCase(Locale.ROOT).trim().replaceAll("[.!?]+$", "");
        if (t.startsWith("open ")) {
            openApp(t.substring(5).trim());
        } else if (t.startsWith("call ")) {
            call(t.substring(5).trim());
        } else if (t.startsWith("set alarm") || t.startsWith("set an alarm") || t.startsWith("wake me")) {
            setAlarm(t);
        } else {
            chat(text);
        }
    }

    private void openApp(String name) {
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String exact = null;
        String partial = null;
        for (ResolveInfo app : pm.queryIntentActivities(query, 0)) {
            String label = app.loadLabel(pm).toString().toLowerCase(Locale.ROOT);
            if (label.equals(name)) exact = app.activityInfo.packageName;
            else if (label.contains(name)) partial = app.activityInfo.packageName;
        }
        String pkg = exact != null ? exact : partial;
        Intent launch = pkg == null ? null : pm.getLaunchIntentForPackage(pkg);
        if (launch == null) {
            say("I could not find an app called " + name);
            return;
        }
        say("Opening " + name);
        startActivity(launch);
    }

    private void call(String who) {
        if (who.matches("[0-9+ ()-]+")) {
            dial(who);
            return;
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingName = who;
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 2);
            return;
        }
        Uri uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(who));
        try (Cursor c = getContentResolver().query(uri,
                new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                say("Calling " + c.getString(0) + ". Tap the call button.");
                dial(c.getString(1));
            } else {
                say("I could not find " + who + " in your contacts.");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == 2 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            call(pendingName);
        } else if (code == 2) {
            say("I need contacts permission to call people by name.");
        }
    }

    private void dial(String number) {
        startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))));
    }

    private void setAlarm(String t) {
        Matcher m = Pattern.compile("(\\d{1,2})[:. ]?(\\d{2})?\\s*(a\\.?m|p\\.?m)?").matcher(t);
        if (!m.find()) {
            say("Tell me a time, like: set alarm for 6:30 am");
            return;
        }
        int hour = Integer.parseInt(m.group(1));
        int minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String half = m.group(3);
        if (half != null) {
            hour = hour % 12 + (half.startsWith("p") ? 12 : 0);
        }
        if (hour > 23 || minute > 59) {
            say("That time does not look right.");
            return;
        }
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute);
        try {
            startActivity(i);
            say(String.format(Locale.ROOT, "Setting an alarm for %02d:%02d", hour, minute));
        } catch (Exception e) {
            say("I could not open your clock app.");
        }
    }

    private void chat(String text) {
        String key = prefs.getString("key", "");
        if (key.isEmpty()) {
            say("Tap API key and paste your Gemini key first.");
            return;
        }
        if (busy) {
            waiting.add(text);
            show("Jarvis", "I will answer that next.");
            return;
        }
        busy = true;
        final JSONObject mine;
        final String body;
        try {
            mine = turn("user", text);
            history.put(mine);
            JSONObject system = new JSONObject().put("parts", new JSONArray().put(new JSONObject()
                    .put("text", "You are Jarvis, a voice assistant in an Android app. Answer briefly in plain text. The app can only chat, open apps, open the dialer for calls, and set alarms. You cannot control smart home devices, so never offer to.")));
            body = new JSONObject().put("system_instruction", system).put("contents", history).toString();
        } catch (Exception e) {
            busy = false;
            say("Something went wrong.");
            return;
        }
        show("Jarvis", "Thinking...");
        final TextView thinking = (TextView) messages.getChildAt(messages.getChildCount() - 1);
        new Thread(() -> {
            String reply = null;
            String error = null;
            try {
                reply = ask(key, body);
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String r = reply;
            final String err = error;
            runOnUiThread(() -> {
                busy = false;
                messages.removeView(thinking);
                try {
                    if (r != null && !r.isEmpty()) {
                        history.put(turn("model", r));
                        while (history.length() > 20) history.remove(0);
                        say(r);
                    } else {
                        history.remove(history.length() - 1);
                        say(err != null ? "Sorry, I could not answer: " + err + ". Please try again."
                                : "I got an empty answer. Please ask again.");
                    }
                } catch (Exception e) {
                    say("Something went wrong.");
                }
                if (!waiting.isEmpty()) chat(waiting.poll());
            });
        }).start();
    }

    private JSONObject turn(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private String ask(String key, String body) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                return request(MODELS[attempt % MODELS.length], key, body);
            } catch (SocketTimeoutException e) {
                last = new Exception("the server is too slow");
            } catch (UnknownHostException e) {
                throw new Exception("no internet connection");
            } catch (IOException e) {
                last = new Exception("network problem");
            } catch (Exception e) {
                last = e;
            }
            Thread.sleep(1000);
        }
        throw last;
    }

    private String request(String model, String key, String body) throws Exception {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("x-goog-api-key", key);
        c.setDoOutput(true);
        try (OutputStream out = c.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        String response = "";
        if (in != null) {
            try (Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
                if (s.hasNext()) response = s.next();
            }
        }
        if (code >= 400) {
            throw new Exception("server code " + code + (code == 429 ? " (free limit reached, try later)" : ""));
        }
        JSONArray parts = new JSONObject(response).getJSONArray("candidates")
                .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.getJSONObject(i);
            if (!p.optBoolean("thought")) sb.append(p.optString("text"));
        }
        return sb.toString().trim();
    }

    @Override
    protected void onDestroy() {
        tts.shutdown();
        super.onDestroy();
    }
}
