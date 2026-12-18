package net.topvl.minioffice;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_OPEN = 1001;
    private final List<Recents.Item> items = new ArrayList<>();
    private RecentAdapter adapter;
    private TextView empty;
    private int textColor, text2Color, cardColor;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        textColor = getResources().getColor(R.color.text);
        text2Color = getResources().getColor(R.color.text2);
        cardColor = getResources().getColor(R.color.card);
        int pad = Ui.dp(this, 16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getResources().getColor(R.color.bg));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(pad, pad + Ui.dp(this, 8), Ui.dp(this, 4), pad);
        header.setBackgroundColor(getResources().getColor(R.color.brand_blue));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo_mark);
        logo.setBackground(Ui.rounded(Color.WHITE, Ui.dp(this, 10)));
        int lp4 = Ui.dp(this, 4);
        logo.setPadding(lp4, lp4, lp4, lp4);
        header.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(Ui.dp(this, 12), 0, 0, 0);
        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        TextView tag = new TextView(this);
        tag.setText(R.string.tagline);
        tag.setTextColor(0xDDFFFFFF);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        titles.addView(title);
        titles.addView(tag);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageButton about = new ImageButton(this);
        about.setImageResource(R.drawable.ic_info);
        about.setColorFilter(Color.WHITE);
        about.setBackground(null);
        about.setContentDescription(getString(R.string.about));
        about.setOnClickListener(v -> showAbout());
        int ib = Ui.dp(this, 12);
        about.setPadding(ib, ib, ib, ib);
        header.addView(about);
        root.addView(header);

        // Actions
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(Ui.dp(this, 10), pad, Ui.dp(this, 10), Ui.dp(this, 6));
        actions.addView(action(R.drawable.ic_folder, R.string.open_file, getResources().getColor(R.color.brand_orange), v -> pickFile()), weight());
        actions.addView(action(R.drawable.ic_new_doc, R.string.new_doc, FileKind.DOCX.color, v -> newDoc(FileKind.DOCX)), weight());
        actions.addView(action(R.drawable.ic_new_sheet, R.string.new_sheet, FileKind.XLSX.color, v -> newDoc(FileKind.XLSX)), weight());
        root.addView(actions);

        // Recent header
        LinearLayout rh = new LinearLayout(this);
        rh.setGravity(Gravity.CENTER_VERTICAL);
        rh.setPadding(pad, Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 4));
        TextView rt = new TextView(this);
        rt.setText(R.string.recent);
        rt.setTextColor(text2Color);
        rt.setTypeface(Typeface.DEFAULT_BOLD);
        rt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        rh.addView(rt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView clear = new TextView(this);
        clear.setText(R.string.clear_recent);
        clear.setTextColor(getResources().getColor(R.color.brand_blue));
        clear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        clear.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage(R.string.clear_recent)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    Recents.clear(this);
                    refresh();
                }).setNegativeButton(R.string.cancel, null).show());
        rh.addView(clear);
        root.addView(rh);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), Ui.dp(this, 10));
        list.setClipToPadding(false);
        adapter = new RecentAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> openRecent(items.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            final Recents.Item it = items.get(pos);
            new AlertDialog.Builder(this).setTitle(it.name).setMessage(R.string.remove_recent)
                    .setPositiveButton(R.string.ok, (d, w) -> {
                        Recents.remove(this, it.uri);
                        refresh();
                    }).setNegativeButton(R.string.cancel, null).show();
            return true;
        });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        android.widget.FrameLayout listFrame = new android.widget.FrameLayout(this);
        listFrame.addView(list);
        empty = new TextView(this);
        empty.setText(R.string.no_recent);
        empty.setTextColor(text2Color);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(this, 32), Ui.dp(this, 32), Ui.dp(this, 32), Ui.dp(this, 32));
        empty.setLineSpacing(0, 1.3f);
        listFrame.addView(empty, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        list.setEmptyView(empty);
        root.addView(listFrame, llp);

        setContentView(root);
        getWindow().setStatusBarColor(getResources().getColor(R.color.brand_blue_dark));
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        int m = Ui.dp(this, 6);
        lp.setMargins(m, 0, m, 0);
        return lp;
    }

    private View action(int icon, int label, int color, View.OnClickListener l) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        int p = Ui.dp(this, 12);
        v.setPadding(Ui.dp(this, 4), p, Ui.dp(this, 4), p);
        v.setBackground(Ui.rounded(cardColor, Ui.dp(this, 12)));
        v.setElevation(Ui.dp(this, 2));
        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setBackground(Ui.rounded(color, Ui.dp(this, 24)));
        int ip = Ui.dp(this, 10);
        iv.setPadding(ip, ip, ip, ip);
        v.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(textColor);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setPadding(0, Ui.dp(this, 8), 0, 0);
        t.setMaxLines(2);
        v.addView(t);
        v.setClickable(true);
        v.setFocusable(true);
        if (android.os.Build.VERSION.SDK_INT >= 23) v.setForeground(getDrawable(getSelectable()));
        v.setOnClickListener(l);
        return v;
    }

    private int getSelectable() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        items.clear();
        items.addAll(Recents.load(this));
        adapter.notifyDataSetChanged();
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_OPEN);
        } catch (Exception e) {
            Ui.toast(this, Ui.message(e));
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_OPEN || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        int flags = data.getFlags();
        try {
            getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        OpenActivity.open(this, u, null, flags);
    }

    private void openRecent(Recents.Item it) {
        Uri u = Uri.parse(it.uri);
        try (InputStream is = getContentResolver().openInputStream(u)) {
            if (is == null) throw new java.io.IOException();
        } catch (Exception e) {
            Recents.remove(this, it.uri);
            refresh();
            Ui.toast(this, getString(R.string.file_missing));
            return;
        }
        FileKind k;
        try {
            k = FileKind.valueOf(it.kind);
        } catch (Exception e) {
            k = FileKind.UNKNOWN;
        }
        if (k == FileKind.UNKNOWN) {
            OpenActivity.open(this, u, null, 0);
            return;
        }
        Intent i = new Intent(this, k.activity());
        i.setData(u);
        i.putExtra(BaseDocActivity.EXTRA_KIND, k.name());
        i.putExtra(BaseDocActivity.EXTRA_NAME, it.name);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        startActivity(i);
    }

    private void newDoc(FileKind k) {
        Intent i = new Intent(this, k.activity());
        i.putExtra(BaseDocActivity.EXTRA_NEW, true);
        i.putExtra(BaseDocActivity.EXTRA_KIND, k.name());
        i.putExtra(BaseDocActivity.EXTRA_NAME, getString(k == FileKind.DOCX ? R.string.untitled_doc : R.string.untitled_sheet));
        startActivity(i);
    }

    private void showAbout() {
        String ver = "1.0";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            ver = pi.versionName;
        } catch (Exception ignored) {
        }
        int pad = Ui.dp(this, 20);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(pad, pad, pad, Ui.dp(this, 4));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        logo.setBackground(Ui.rounded(Color.WHITE, Ui.dp(this, 10)));
        logo.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        v.addView(logo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView t = new TextView(this);
        t.setTextColor(textColor);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setLineSpacing(0, 1.2f);
        t.setPadding(0, Ui.dp(this, 12), 0, 0);
        t.setText(getString(R.string.app_name) + " – " + getString(R.string.version, ver) + "\n\n"
                + getString(R.string.about_text) + "\n\n" + getString(R.string.developer) + "\n" + getString(R.string.license));
        v.addView(t);
        TextView web = new TextView(this);
        web.setText(R.string.website);
        web.setTextColor(getResources().getColor(R.color.brand_blue));
        web.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        web.setPaintFlags(web.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        web.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        web.setOnClickListener(x -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.website))));
            } catch (Exception ignored) {
            }
        });
        v.addView(web);
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        new AlertDialog.Builder(this).setView(sv).setPositiveButton(R.string.ok, null).show();
    }

    private final class RecentAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int p) {
            return items.get(p);
        }

        @Override
        public long getItemId(int p) {
            return p;
        }

        @Override
        public View getView(int pos, View cv, ViewGroup parent) {
            Holder h;
            if (cv == null) {
                h = new Holder();
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                int p = Ui.dp(MainActivity.this, 10);
                row.setPadding(p, p, p, p);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(MainActivity.this, 44), Ui.dp(MainActivity.this, 44));
                h.badgeHolder = new android.widget.FrameLayout(MainActivity.this);
                row.addView(h.badgeHolder, blp);
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(Ui.dp(MainActivity.this, 12), 0, 0, 0);
                h.name = new TextView(MainActivity.this);
                h.name.setTextColor(textColor);
                h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                h.name.setSingleLine(true);
                h.name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                h.sub = new TextView(MainActivity.this);
                h.sub.setTextColor(text2Color);
                h.sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                texts.addView(h.name);
                texts.addView(h.sub);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                android.widget.FrameLayout card = new android.widget.FrameLayout(MainActivity.this);
                card.setPadding(0, Ui.dp(MainActivity.this, 3), 0, Ui.dp(MainActivity.this, 3));
                row.setBackground(Ui.rounded(cardColor, Ui.dp(MainActivity.this, 10)));
                card.addView(row);
                cv = card;
                cv.setTag(h);
            } else h = (Holder) cv.getTag();
            Recents.Item it = items.get(pos);
            FileKind k;
            try {
                k = FileKind.valueOf(it.kind);
            } catch (Exception e) {
                k = FileKind.UNKNOWN;
            }
            h.badgeHolder.removeAllViews();
            h.badgeHolder.addView(Ui.badge(MainActivity.this, k));
            h.name.setText(it.name);
            h.sub.setText(DateUtils.getRelativeTimeSpanString(it.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
            return cv;
        }
    }

    private static final class Holder {
        android.widget.FrameLayout badgeHolder;
        TextView name, sub;
    }
}
