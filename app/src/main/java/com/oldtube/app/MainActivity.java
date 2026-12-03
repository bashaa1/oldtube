package com.oldtube.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private EditText input;
    private TextView status;
    private ListView list;
    private Button more;
    private final List<Invidious.Video> items = new ArrayList<Invidious.Video>();
    private BaseAdapter adapter;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String lastQuery = "";
    private int page = 1;
    private boolean busy;

    private final ExecutorService thumbPool = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(3 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap v) {
            return v.getRowBytes() * v.getHeight();
        }
    };

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Net.init(getApplicationContext());
        SharedPreferences sp = getSharedPreferences("oldtube", MODE_PRIVATE);
        Invidious.manual = sp.getString("server", "");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(8), dp(8), dp(8), dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        input = new EditText(this);
        input.setHint("Search YouTube");
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        row.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = new Button(this);
        go.setText("Go");
        row.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        Button srv = new Button(this);
        srv.setText("Server");
        row.addView(srv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setText("Type something and press Go.");
        status.setPadding(dp(4), dp(6), dp(4), dp(6));
        root.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        list = new ListView(this);
        more = new Button(this);
        more.setText("More results");
        more.setEnabled(false);
        list.addFooterView(more, null, false); // must be added before setAdapter on Android < 4.4
        adapter = new ResultsAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startSearch(input.getText().toString().trim());
            }
        });
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSearch(lastQuery, page + 1, true);
            }
        });
        srv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askServer();
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                startSearch(input.getText().toString().trim());
                return true;
            }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < 0 || pos >= items.size()) return; // footer button
                Invidious.Video vid = items.get(pos);
                Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                i.putExtra("id", vid.id);
                i.putExtra("title", vid.title);
                startActivity(i);
            }
        });
    }

    @Override
    protected void onDestroy() {
        thumbPool.shutdownNow();
        super.onDestroy();
    }

    private void startSearch(String q) {
        if (q.length() == 0) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        runSearch(q, 1, false);
    }

    private void runSearch(final String q, final int pg, final boolean append) {
        if (busy) return;
        busy = true;
        more.setEnabled(false);
        status.setText("Searching...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Invidious.Video> r = Invidious.search(q, pg);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            lastQuery = q;
                            page = pg;
                            if (!append) items.clear();
                            items.addAll(r);
                            adapter.notifyDataSetChanged();
                            status.setText(items.isEmpty() ? "No results." : items.size() + " results");
                            more.setEnabled(!r.isEmpty());
                            if (!append) list.setSelection(0);
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            more.setEnabled(!items.isEmpty());
                            status.setText("Error: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void askServer() {
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint("https://your-invidious-server");
        e.setText(Invidious.manual == null ? "" : Invidious.manual);
        new AlertDialog.Builder(this)
                .setTitle("Invidious server (empty = automatic)")
                .setView(e)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Invidious.manual = e.getText().toString().trim();
                        getSharedPreferences("oldtube", MODE_PRIVATE).edit()
                                .putString("server", Invidious.manual).commit();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    static String fmt(int s) {
        int h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        if (h > 0) return h + ":" + (m < 10 ? "0" : "") + m + ":" + (x < 10 ? "0" : "") + x;
        return m + ":" + (x < 10 ? "0" : "") + x;
    }

    private void loadThumb(final String id, final ImageView iv) {
        Bitmap cached = thumbs.get(id);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setImageDrawable(null);
        final String url = Invidious.thumbUrl(id);
        if (url == null) return;
        try {
            thumbPool.execute(new Runnable() {
                @Override
                public void run() {
                    HttpURLConnection c = null;
                    try {
                        c = Net.open(url, null, 8000);
                        if (c.getResponseCode() != 200) return;
                        InputStream in = c.getInputStream();
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inPreferredConfig = Bitmap.Config.RGB_565;
                        o.inSampleSize = 2;
                        final Bitmap bm = BitmapFactory.decodeStream(in, null, o);
                        in.close();
                        if (bm == null) return;
                        thumbs.put(id, bm);
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                // only set it if this row still shows the same video
                                if (id.equals(iv.getTag())) iv.setImageBitmap(bm);
                            }
                        });
                    } catch (Exception ignored) {
                    } finally {
                        if (c != null) c.disconnect();
                    }
                }
            });
        } catch (Exception ignored) {
            // pool already shut down
        }
    }

    private class ResultsAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int i) {
            return items.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View cv, ViewGroup parent) {
            LinearLayout row;
            ImageView iv;
            TextView t1, t2;
            if (cv == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(6), dp(6), dp(6), dp(6));

                iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundColor(Color.parseColor("#333333"));
                row.addView(iv, new LinearLayout.LayoutParams(dp(128), dp(72)));

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(10), 0, 0, 0);
                t1 = new TextView(MainActivity.this);
                t1.setTextSize(15);
                t1.setTypeface(Typeface.DEFAULT_BOLD);
                t1.setMaxLines(3);
                t2 = new TextView(MainActivity.this);
                t2.setTextSize(12);
                t2.setTextColor(Color.GRAY);
                col.addView(t1);
                col.addView(t2);
                row.addView(col, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                row = (LinearLayout) cv;
                iv = (ImageView) row.getChildAt(0);
                LinearLayout col = (LinearLayout) row.getChildAt(1);
                t1 = (TextView) col.getChildAt(0);
                t2 = (TextView) col.getChildAt(1);
            }
            Invidious.Video v = items.get(i);
            t1.setText(v.title);
            t2.setText(v.author + "  ·  " + fmt(v.seconds));
            iv.setTag(v.id);
            loadThumb(v.id, iv);
            return row;
        }
    }
}
