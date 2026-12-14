package com.example.workhours;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 工时记录 - single-activity work-hours tracker.
 * Features (matched to the user's Claude web version, 2026-12-13):
 *  - monthly calendar, each day shows hours + pay
 *  - monthly totals (hours + estimated income)
 *  - half-month settlement: 1-15th and 16th-month end
 *  - entry by start/end time (break minutes deducted) OR direct hours+minutes
 *  - editable hourly rate (default 24)
 *  - CSV export, JSON backup / restore (records live only on the phone)
 */
public class MainActivity extends Activity {

    private static final int REQ_EXPORT_CSV = 1;
    private static final int REQ_BACKUP = 2;
    private static final int REQ_RESTORE = 3;

    private SharedPreferences prefs;
    private int viewYear;
    private int viewMonth; // 0-based
    private LinearLayout root;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("workhours", MODE_PRIVATE);
        Calendar now = Calendar.getInstance();
        viewYear = now.get(Calendar.YEAR);
        viewMonth = now.get(Calendar.MONTH);
        render();
    }

    private float rate() {
        return prefs.getFloat("rate", 24f);
    }

    private String key(int y, int m, int d) {
        return String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d);
    }

    /** Minutes worked on a day, 0 if none recorded. */
    private int minutesOn(int y, int m, int d) {
        return prefs.getInt("min:" + key(y, m, d), 0);
    }

    private double payFor(int minutes) {
        return minutes / 60.0 * rate();
    }

    private String fmtHours(int minutes) {
        int h = minutes / 60;
        int min = minutes % 60;
        if (min == 0) return h + "h";
        return h + "h " + min + "m";
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, float size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(Color.rgb(30, 30, 30));
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private void render() {
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(root);

        // Header: < 2026年12月 >
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button prev = new Button(this);
        prev.setText("<");
        prev.setOnClickListener(v -> shiftMonth(-1));
        Button next = new Button(this);
        next.setText(">");
        next.setOnClickListener(v -> shiftMonth(1));
        TextView title = text(viewYear + "年" + (viewMonth + 1) + "月", 22, true);
        title.setGravity(Gravity.CENTER);
        header.addView(prev);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(next);
        root.addView(header);

        Calendar cal = Calendar.getInstance();
        cal.set(viewYear, viewMonth, 1);
        int daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH);

        int totalMin = 0;
        int firstHalfMin = 0, firstHalfDays = 0;
        int secondHalfMin = 0, secondHalfDays = 0;
        for (int d = 1; d <= daysInMonth; d++) {
            int min = minutesOn(viewYear, viewMonth, d);
            totalMin += min;
            if (min > 0) {
                if (d <= 15) { firstHalfMin += min; firstHalfDays++; }
                else { secondHalfMin += min; secondHalfDays++; }
            }
        }

        TextView summary = text(
                "本月工时  " + fmtHours(totalMin) + "\n本月收入（估算）  " +
                String.format(Locale.US, "%.2f", payFor(totalMin)) +
                "   （时薪 " + trimRate(rate()) + "）", 18, true);
        summary.setPadding(0, dp(16), 0, dp(8));
        root.addView(summary);

        TextView half = text(
                "半月结算（1–15日 / 16日–月末）\n" +
                "上半月 · " + (viewMonth + 1) + "月1–15日：出勤 " + firstHalfDays + " 天 · " +
                fmtHours(firstHalfMin) + " · " + String.format(Locale.US, "%.2f", payFor(firstHalfMin)) + "\n" +
                "下半月 · " + (viewMonth + 1) + "月16–" + daysInMonth + "日：出勤 " + secondHalfDays + " 天 · " +
                fmtHours(secondHalfMin) + " · " + String.format(Locale.US, "%.2f", payFor(secondHalfMin)), 15, false);
        half.setPadding(0, dp(4), 0, dp(16));
        root.addView(half);

        // Weekday header, Monday first
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(7);
        String[] weekdays = {"一", "二", "三", "四", "五", "六", "日"};
        for (String w : weekdays) {
            TextView t = text(w, 14, true);
            t.setGravity(Gravity.CENTER);
            grid.addView(t, cellParams());
        }

        int firstDow = cal.get(Calendar.DAY_OF_WEEK); // Sun=1 .. Sat=7
        int blanks = (firstDow + 5) % 7; // Monday-first offset
        for (int i = 0; i < blanks; i++) {
            grid.addView(text("", 14, false), cellParams());
        }

        Calendar today = Calendar.getInstance();
        for (int d = 1; d <= daysInMonth; d++) {
            final int day = d;
            int min = minutesOn(viewYear, viewMonth, d);
            Button cell = new Button(this);
            cell.setAllCaps(false);
            if (min > 0) {
                cell.setText(d + "\n" + String.format(Locale.US, "%.1fh", min / 60.0) +
                        "\n" + Math.round(payFor(min)));
            } else {
                cell.setText(String.valueOf(d));
            }
            cell.setTextSize(13);
            boolean isToday = today.get(Calendar.YEAR) == viewYear
                    && today.get(Calendar.MONTH) == viewMonth
                    && today.get(Calendar.DAY_OF_MONTH) == d;
            if (isToday) cell.setBackgroundColor(Color.rgb(190, 215, 255));
            cell.setOnClickListener(v -> editDay(day));
            grid.addView(cell, cellParams());
        }
        root.addView(grid);

        // Bottom actions
        LinearLayout actions1 = new LinearLayout(this);
        actions1.setOrientation(LinearLayout.HORIZONTAL);
        actions1.setPadding(0, dp(16), 0, 0);
        Button rateBtn = new Button(this);
        rateBtn.setText("改时薪");
        rateBtn.setOnClickListener(v -> editRate());
        Button csvBtn = new Button(this);
        csvBtn.setText("导出CSV");
        csvBtn.setOnClickListener(v -> createDocument(REQ_EXPORT_CSV, "workhours.csv", "text/csv"));
        actions1.addView(rateBtn, weightParams());
        actions1.addView(csvBtn, weightParams());
        root.addView(actions1);

        LinearLayout actions2 = new LinearLayout(this);
        actions2.setOrientation(LinearLayout.HORIZONTAL);
        Button backupBtn = new Button(this);
        backupBtn.setText("备份记录");
        backupBtn.setOnClickListener(v -> createDocument(REQ_BACKUP, "workhours-backup.json", "application/json"));
        Button restoreBtn = new Button(this);
        restoreBtn.setText("恢复备份");
        restoreBtn.setOnClickListener(v -> openDocument());
        actions2.addView(backupBtn, weightParams());
        actions2.addView(restoreBtn, weightParams());
        root.addView(actions2);

        TextView hint = text("点某一天就能填那天的工时。记录只存在这台手机里，记得偶尔备份一次，卸载或换手机前一定要先备份。", 13, false);
        hint.setPadding(0, dp(12), 0, 0);
        root.addView(hint);

        setContentView(scroll);
    }

    private GridLayout.LayoutParams cellParams() {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.width = 0;
        p.height = dp(64);
        p.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        return p;
    }

    private LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private String trimRate(float r) {
        if (r == Math.floor(r)) return String.valueOf((int) r);
        return String.valueOf(r);
    }

    private void shiftMonth(int delta) {
        viewMonth += delta;
        if (viewMonth < 0) { viewMonth = 11; viewYear--; }
        if (viewMonth > 11) { viewMonth = 0; viewYear++; }
        render();
    }

    private EditText field(String hint, String value, boolean numeric) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        return e;
    }

    private void editDay(final int day) {
        String k = key(viewYear, viewMonth, day);
        int existing = minutesOn(viewYear, viewMonth, day);
        String meta = prefs.getString("meta:" + k, ""); // mode|start|end|break
        String[] parts = meta.split("\\|", -1);

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), 0);

        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton byTime = new RadioButton(this);
        byTime.setText("上下班时间");
        RadioButton byHours = new RadioButton(this);
        byHours.setText("直接填工时");
        modes.addView(byTime);
        modes.addView(byHours);
        form.addView(modes);

        LinearLayout timeForm = new LinearLayout(this);
        timeForm.setOrientation(LinearLayout.VERTICAL);
        EditText start = field("上班时间，如 09:00", parts.length > 1 ? parts[1] : "", false);
        EditText end = field("下班时间，如 20:30", parts.length > 2 ? parts[2] : "", false);
        EditText breakMin = field("休息分钟（不扣就填 0）", parts.length > 3 ? parts[3] : "0", true);
        timeForm.addView(start);
        timeForm.addView(end);
        timeForm.addView(breakMin);
        form.addView(timeForm);

        LinearLayout hoursForm = new LinearLayout(this);
        hoursForm.setOrientation(LinearLayout.HORIZONTAL);
        EditText hours = field("小时", existing > 0 ? String.valueOf(existing / 60) : "", true);
        EditText mins = field("分钟", existing > 0 ? String.valueOf(existing % 60) : "", true);
        hoursForm.addView(hours, weightParams());
        hoursForm.addView(mins, weightParams());
        form.addView(hoursForm);

        boolean startWithHours = parts.length > 0 && parts[0].equals("hours");
        byHours.setChecked(startWithHours);
        byTime.setChecked(!startWithHours);
        timeForm.setVisibility(startWithHours ? View.GONE : View.VISIBLE);
        hoursForm.setVisibility(startWithHours ? View.VISIBLE : View.GONE);
        modes.setOnCheckedChangeListener((group, checkedId) -> {
            boolean h = byHours.isChecked();
            timeForm.setVisibility(h ? View.GONE : View.VISIBLE);
            hoursForm.setVisibility(h ? View.VISIBLE : View.GONE);
        });

        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle((viewMonth + 1) + "月" + day + "日");
        b.setView(form);
        b.setPositiveButton("保存", (dialog, which) -> {
            int minutes;
            String newMeta;
            if (byHours.isChecked()) {
                minutes = parseInt(hours.getText().toString()) * 60
                        + parseInt(mins.getText().toString());
                newMeta = "hours|||0";
            } else {
                int s = parseTime(start.getText().toString());
                int e = parseTime(end.getText().toString());
                if (s < 0 || e < 0) {
                    toast("时间格式不对，要像 09:00 这样填");
                    return;
                }
                if (e <= s) e += 24 * 60; // overnight shift
                minutes = e - s - parseInt(breakMin.getText().toString());
                newMeta = "time|" + start.getText().toString().trim() + "|"
                        + end.getText().toString().trim() + "|"
                        + breakMin.getText().toString().trim();
            }
            if (minutes <= 0) {
                toast("工时要大于 0，休息时间是不是填太多了？");
                return;
            }
            prefs.edit()
                    .putInt("min:" + k, minutes)
                    .putString("meta:" + k, newMeta)
                    .apply();
            render();
        });
        if (existing > 0) {
            b.setNeutralButton("删除这天", (dialog, which) -> {
                prefs.edit().remove("min:" + k).remove("meta:" + k).apply();
                render();
            });
        }
        b.setNegativeButton("取消", null);
        b.show();
    }

    private int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /** "9:05" -> 545, -1 if invalid. */
    private int parseTime(String s) {
        String[] p = s.trim().split(":");
        if (p.length != 2) return -1;
        try {
            int h = Integer.parseInt(p[0].trim());
            int m = Integer.parseInt(p[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (Exception e) {
            return -1;
        }
    }

    private void editRate() {
        EditText input = field("时薪，如 24", trimRate(rate()), false);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        new AlertDialog.Builder(this)
                .setTitle("时薪")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    try {
                        float r = Float.parseFloat(input.getText().toString().trim());
                        if (r > 0) {
                            prefs.edit().putFloat("rate", r).apply();
                            render();
                        }
                    } catch (Exception e) {
                        toast("时薪格式不对");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void createDocument(int requestCode, String name, String mime) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(intent, requestCode);
    }

    private void openDocument() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        startActivityForResult(intent, REQ_RESTORE);
    }

    /** All recorded days, date -> minutes, sorted by date. */
    private TreeMap<String, Integer> allDays() {
        TreeMap<String, Integer> map = new TreeMap<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getKey().startsWith("min:") && entry.getValue() instanceof Integer) {
                map.put(entry.getKey().substring(4), (Integer) entry.getValue());
            }
        }
        return map;
    }

    private String buildCsv() {
        StringBuilder sb = new StringBuilder("日期,工时(分钟),工时,时薪,工资\n");
        for (Map.Entry<String, Integer> e : allDays().entrySet()) {
            sb.append(e.getKey()).append(',')
              .append(e.getValue()).append(',')
              .append(fmtHours(e.getValue())).append(',')
              .append(trimRate(rate())).append(',')
              .append(String.format(Locale.US, "%.2f", payFor(e.getValue())))
              .append('\n');
        }
        return sb.toString();
    }

    private String buildBackup() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("rate", rate());
            JSONObject days = new JSONObject();
            for (Map.Entry<String, Integer> e : allDays().entrySet()) {
                days.put(e.getKey(), e.getValue());
            }
            obj.put("days", days);
            JSONObject metas = new JSONObject();
            for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                if (entry.getKey().startsWith("meta:")) {
                    metas.put(entry.getKey().substring(5), String.valueOf(entry.getValue()));
                }
            }
            obj.put("meta", metas);
            return obj.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    private void restoreBackup(String json) {
        try {
            JSONObject obj = new JSONObject(json);
            SharedPreferences.Editor editor = prefs.edit();
            // Clear existing day records first so restore is exact.
            for (String k : prefs.getAll().keySet()) {
                if (k.startsWith("min:") || k.startsWith("meta:")) editor.remove(k);
            }
            JSONObject days = obj.optJSONObject("days");
            if (days != null) {
                java.util.Iterator<String> it = days.keys();
                while (it.hasNext()) {
                    String date = it.next();
                    editor.putInt("min:" + date, days.getInt(date));
                }
            }
            JSONObject metas = obj.optJSONObject("meta");
            if (metas != null) {
                java.util.Iterator<String> it = metas.keys();
                while (it.hasNext()) {
                    String date = it.next();
                    editor.putString("meta:" + date, metas.getString(date));
                }
            }
            if (obj.has("rate")) editor.putFloat("rate", (float) obj.getDouble("rate"));
            editor.apply();
            render();
            toast("恢复完成");
        } catch (Exception e) {
            toast("这个文件读不了，确认一下是不是备份文件");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (requestCode == REQ_EXPORT_CSV || requestCode == REQ_BACKUP) {
                String content = requestCode == REQ_EXPORT_CSV ? buildCsv() : buildBackup();
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new IllegalStateException("no output");
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.close();
                toast("已保存");
            } else if (requestCode == REQ_RESTORE) {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new IllegalStateException("no input");
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line).append('\n');
                reader.close();
                restoreBackup(sb.toString());
            }
        } catch (Exception e) {
            toast("操作失败，再试一次");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
