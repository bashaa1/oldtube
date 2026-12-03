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
import android.widget.FrameLayout;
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

    private static final int BG = Color.parseColor("#0F0F0F");
    private static final int RED = Color.parseColor("#FF0000");
    private static final int GREY = Color.parseColor("#AAAAAA");

    private EditText input;
    private TextView status;
    private ListView list;
    private Button more;
    private final List<Invidious.Video> items = new ArrayList<Invidious.Video>();
    private BaseAdapter adapter;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String lastQuery = ""; // "" means the home (trending) page
    private int page = 1;
    private boolean busy;
    private int thumbH;

    private final ExecutorService thumbPool = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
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
        thumbH = getResources().getDisplayMetrics().widthPixels * 9 / 16;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ---- top bar: logo + Home + Server
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(6), dp(6), dp(0));

        TextView logo = new TextView(this);
        logo.setText("▶ OldTube");
        logo.setTextColor(Color.WHITE);
        logo.setTextSize(20);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(logo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button home = new Button(this);
        home.setText("Home");
        top.addView(home, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        Button srv = new Button(this);
        srv.setText("Server");
        top.addView(srv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- search row
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), 0, dp(6), 0);

        input = new EditText(this);
        input.setHint("Search");
        input.setHintTextColor(GREY);
        input.setTextColor(Color.WHITE);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        row.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = new Button(this);
        go.setText("Go");
        row.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextColor(GREY);
        status.setPadding(dp(12), dp(6), dp(12), dp(6));
        root.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        list = new ListView(this);
        list.setDivider(null);
        list.setCacheColorHint(BG);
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
        home.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                input.setText("");
                runSearch("", 1, false);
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

        runSearch("", 1, false); // open on the home page
    }

    @Override
    protected void onDestroy() {
        thumbPool.shutdownNow();
        super.onDestroy();
    }

    private void startSearch(String q) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        runSearch(q, 1, false);
    }

    private void runSearch(final String q, final int pg, final boolean append) {
        if (busy) return;
        busy = true;
        more.setEnabled(false);
        status.setTextColor(GREY);
        status.setText(q.length() == 0 ? "Loading trending videos..." : "Searching...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Invidious.Video> r =
                            q.length() == 0 ? Invidious.home() : Invidious.search(q, pg);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            lastQuery = q;
                            page = pg;
                            if (!append) items.clear();
                            items.addAll(r);
                            adapter.notifyDataSetChanged();
                            if (items.isEmpty()) {
                                status.setText("No videos found.");
                            } else {
                                status.setText(q.length() == 0 ? "Trending" : "Results for: " + q);
                            }
                            more.setEnabled(q.length() > 0 && !r.isEmpty());
                            if (!append) list.setSelection(0);
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            more.setEnabled(lastQuery.length() > 0 && !items.isEmpty());
                            status.setTextColor(Color.parseColor("#FF8080"));
                            status.setText("Error: " + e.getMessage()
                                    + "\n(tap Home to retry, or Server to pick a server)");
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
                        runSearch(lastQuery, 1, false);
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

    private void loadThumb(final String id, String thumbUrl, final ImageView iv) {
        Bitmap cached = thumbs.get(id);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setImageDrawable(null);
        final String url = thumbUrl != null ? thumbUrl : Invidious.thumbUrl(id);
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

    /** One YouTube-style card: big 16:9 thumbnail with duration badge, title and channel below. */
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
            LinearLayout card;
            ImageView iv;
            TextView dur, t1, t2;
            if (cv == null) {
                card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(0, 0, 0, dp(14));

                FrameLayout box = new FrameLayout(MainActivity.this);
                iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundColor(Color.parseColor("#272727"));
                box.addView(iv, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, thumbH));
                dur = new TextView(MainActivity.this);
                dur.setTextColor(Color.WHITE);
                dur.setTextSize(12);
                dur.setBackgroundColor(Color.parseColor("#CC000000"));
                dur.setPadding(dp(5), dp(1), dp(5), dp(1));
                FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.RIGHT);
                dl.setMargins(0, 0, dp(8), dp(8));
                box.addView(dur, dl);
                card.addView(box, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, thumbH));

                t1 = new TextView(MainActivity.this);
                t1.setTextColor(Color.WHITE);
                t1.setTextSize(15);
                t1.setMaxLines(2);
                t1.setPadding(dp(12), dp(8), dp(12), 0);
                card.addView(t1);

                t2 = new TextView(MainActivity.this);
                t2.setTextColor(GREY);
                t2.setTextSize(12);
                t2.setPadding(dp(12), dp(2), dp(12), 0);
                card.addView(t2);
            } else {
                card = (LinearLayout) cv;
                FrameLayout box = (FrameLayout) card.getChildAt(0);
                iv = (ImageView) box.getChildAt(0);
                dur = (TextView) box.getChildAt(1);
                t1 = (TextView) card.getChildAt(1);
                t2 = (TextView) card.getChildAt(2);
            }
            Invidious.Video v = items.get(i);
            t1.setText(v.title);
            t2.setText(v.author);
            dur.setText(fmt(v.seconds));
            dur.setVisibility(v.seconds > 0 ? View.VISIBLE : View.GONE);
            iv.setTag(v.id);
            loadThumb(v.id, v.thumb, iv);
            return card;
        }
    }
}
