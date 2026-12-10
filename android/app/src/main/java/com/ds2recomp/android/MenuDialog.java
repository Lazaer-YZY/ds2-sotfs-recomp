package com.ds2recomp.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * The in-game menu (the owner, 2026-12-09: "improve the menu to look like ds3? Much cleaner and can be used with
 * controller. Lower face button should still be confirm and right should be back when navigating menu. Should be renamed
 * menu vs ctrl"), the layout of the Dark Souls III port's menu (its CtrlDialog, 0441 / 0452):
 *   - tabs along the top (tap one, or L1 / R1), Pause and Quit at the top right;
 *   - each tab a page of one-line rows (MenuRows) in two columns, scrolled when a tab holds more than fits;
 *   - the focused row's help on one line at the bottom, a key legend under it, Cancel and Apply at the bottom right.
 * With a controller: the d-pad moves through the rows in all four directions (left / right between the columns; up from
 * the top to Pause or Quit, down from the bottom to Cancel or Apply), greyed rows skipped. The confirm button (the lower
 * face button, A on an Xbox layout) chooses a row: a list then changes with left / right until confirm or back again;
 * an action, Pause, Quit, Cancel or Apply is used at once. The back button (the right face button, B) leaves a chosen
 * row, else closes the menu without applying. Start applies. When the player swapped A and B in Controller buttons
 * (PadRemap), confirm and back follow, as in the game.
 */
final class MenuDialog {
    private final Activity activity;
    private final boolean swapConfirm;

    /** One tab: its rows and headings, in order. */
    private static final class Page {
        final String name;
        final List<View> views = new ArrayList<>();
        TextView tab;
        Page(String name) { this.name = name; }
    }

    private final List<Page> pages = new ArrayList<>();
    private Page at;
    private int current = -1;
    private LinearLayout left, right;
    private ScrollView scroll;
    private TextView hintLine, keysLine, pause, quit, cancel, apply;
    private MenuRows.Choice editing;
    private Dialog dialog;
    private Runnable onPause, onQuit, onApply, onDismissed;
    private String pauseText = "Pause";
    private final List<View> laidOut = new ArrayList<>();

    private static final String KEYS = "A choose   B back   Start apply   L1 R1 tabs";
    private static final String KEYS_EDITING = "◀ ▶ change   A or B done   Start apply   L1 R1 tabs";

    /** swapConfirm: the player's controller map sends A to the right face button (PadRemap A/B swapped). */
    MenuDialog(Activity activity, boolean swapConfirm) {
        this.activity = activity;
        this.swapConfirm = swapConfirm;
    }

    private int dp(float value) { return MenuRows.dp(activity, value); }

    // ---- building ----

    void page(String name) {
        at = new Page(name);
        pages.add(at);
    }

    /** A small heading inside a tab. */
    void heading(String text) {
        TextView t = MenuRows.text(activity, text.toUpperCase(java.util.Locale.ROOT), 11, 0xFF9A9A9A);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(10), dp(8), 0, dp(2));
        at.views.add(t);
    }

    private <T extends MenuRows.Row> T row(T row, String help) {
        row.help = help == null ? "" : help;
        row.activated = v -> { if (hintLine != null) hintLine.setText(((MenuRows.Row) v).help); };
        row.setId(View.generateViewId());
        at.views.add(row);
        return row;
    }

    MenuRows.Choice choice(String label, int selected, String help, String... items) {
        return row(new MenuRows.Choice(activity, label, items.clone(), selected), help);
    }

    MenuRows.Toggle toggle(String label, boolean on, String help) {
        return row(new MenuRows.Toggle(activity, label, on), help);
    }

    MenuRows.Slider slider(String label, int max, int progress, MenuRows.Format format, String help) {
        return row(new MenuRows.Slider(activity, label, max, progress, format), help);
    }

    /** A row that does something when used; {@code value} shown at its right (null: only "›"). */
    MenuRows.Action action(String label, String value, String help, Runnable used) {
        MenuRows.Action a = row(new MenuRows.Action(activity, label, value), help);
        a.setOnClickListener(v -> used.run());
        return a;
    }

    void setPause(String text, Runnable action) { pauseText = text; onPause = action; }
    void setQuit(Runnable action) { onQuit = action; }
    void setApply(Runnable action) { onApply = action; }
    void setOnDismissed(Runnable action) { onDismissed = action; }

    void dismiss() { if (dialog != null) dialog.dismiss(); }

    // ---- tabs and layout ----

    private TextView barButton(String text, int color) {
        TextView b = MenuRows.text(activity, text, 15, color);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(MenuRows.rowBackground(activity));
        b.setId(View.generateViewId());
        b.setOnFocusChangeListener((v, has) -> { if (has && hintLine != null) hintLine.setText(""); });
        return b;
    }

    private void tab(int index) {
        if (pages.isEmpty()) return;
        index = ((index % pages.size()) + pages.size()) % pages.size();
        boolean changed = index != current;
        current = index;
        for (int i = 0; i < pages.size(); ++i) {
            TextView t = pages.get(i).tab;
            boolean on = i == index;
            t.setTextColor(on ? Color.WHITE : 0xFF9A9A9A);
            t.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            t.setBackground(on ? underline() : null);
        }
        if (changed) {
            edit(null);
            layOut();
            scroll.scrollTo(0, 0);
            hintLine.setText("");
            View first = firstRow();
            if (first != null) first.requestFocusFromTouch();
        }
    }

    /** The selected tab's amber line under its name. */
    private android.graphics.drawable.Drawable underline() {
        GradientDrawable line = new GradientDrawable();
        line.setColor(MenuRows.AMBER);
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(
            new android.graphics.drawable.Drawable[] {line});
        d.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        d.setLayerHeight(0, dp(3));
        return d;
    }

    /** The current page's rows in two columns, top to bottom then left to right (a heading starts a column). */
    private void layOut() {
        Page p = pages.get(current);
        for (View v : laidOut) if (v.getParent() != null) ((LinearLayout) v.getParent()).removeView(v);
        left.removeAllViews();
        right.removeAllViews();
        List<View> shown = p.views;
        int split = (shown.size() + 1) / 2;
        if (split > 0 && split < shown.size() && !shown.get(split - 1).isFocusable()) --split;
        for (int i = 0; i < shown.size(); ++i) {
            (i < split ? left : right).addView(shown.get(i), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        laidOut.clear();
        laidOut.addAll(shown);
    }

    private View firstRow() {
        for (View v : laidOut) if (usable(v)) return v;
        return null;
    }

    // ---- the controller's navigation ----

    private static boolean usable(View v) { return v != null && v.isFocusable() && v.isEnabled() && v.getVisibility() == View.VISIBLE; }

    private static List<View> usableRows(LinearLayout column) {
        List<View> out = new ArrayList<>();
        for (int i = 0; i < column.getChildCount(); ++i) if (usable(column.getChildAt(i))) out.add(column.getChildAt(i));
        return out;
    }

    private void edit(MenuRows.Choice row) {
        if (editing != null) editing.setEditing(false);
        editing = row;
        if (row != null) row.setEditing(true);
        if (keysLine != null) keysLine.setText(row != null ? KEYS_EDITING : KEYS);
    }

    /** The row of {@code column} nearest {@code from} in height. */
    private static View nearest(List<View> column, View from) {
        View best = null;
        int[] a = new int[2];
        from.getLocationOnScreen(a);
        int y = a[1] + from.getHeight() / 2, bestDistance = Integer.MAX_VALUE;
        for (View v : column) {
            v.getLocationOnScreen(a);
            int d = Math.abs(a[1] + v.getHeight() / 2 - y);
            if (d < bestDistance) { bestDistance = d; best = v; }
        }
        return best;
    }

    /** One d-pad step: along a column (Pause or Quit above it, Cancel or Apply below), across the columns and bars. */
    private void move(int dx, int dy) {
        View f = dialog.getCurrentFocus();
        List<View> l = usableRows(left), r = usableRows(right);
        int li = l.indexOf(f), ri = r.indexOf(f);
        View to = null;
        if (li >= 0 || ri >= 0) {
            boolean inLeft = li >= 0;
            List<View> col = inLeft ? l : r;
            int i = inLeft ? li : ri;
            if (dy != 0) {
                int j = i + dy;
                to = j < 0 ? (inLeft ? pause : quit) : j >= col.size() ? (inLeft ? cancel : apply) : col.get(j);
            } else if ((dx > 0) == inLeft) {
                List<View> other = inLeft ? r : l;
                if (!other.isEmpty()) to = nearest(other, f);
            }
        } else if (f == pause || f == quit) {
            if (dx > 0 && f == pause) to = quit;
            else if (dx < 0 && f == quit) to = pause;
            else if (dy > 0) to = f == quit && !r.isEmpty() ? r.get(0) : !l.isEmpty() ? l.get(0) : cancel;
        } else if (f == cancel || f == apply) {
            if (dx > 0 && f == cancel) to = apply;
            else if (dx < 0 && f == apply) to = cancel;
            else if (dy < 0) {
                List<View> col = f == apply && !r.isEmpty() ? r : l;
                to = col.isEmpty() ? pause : col.get(col.size() - 1);
            }
        } else {
            to = !l.isEmpty() ? l.get(0) : pause;
        }
        if (to != null) to.requestFocus();
    }

    // ---- the dialog ----

    void show() {
        hintLine = MenuRows.text(activity, "", 13, 0xFFBBBBBB);
        hintLine.setSingleLine(false);
        hintLine.setMaxLines(2);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(6), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2202124);
        bg.setCornerRadius(dp(12));
        root.setBackground(bg);

        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tabs = new LinearLayout(activity);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.addView(MenuRows.text(activity, "L1", 11, 0xFF777777));
        for (int i = 0; i < pages.size(); ++i) {
            final int index = i;
            TextView t = MenuRows.text(activity, pages.get(i).name, 15, 0xFF9A9A9A);
            t.setPadding(dp(10), dp(10), dp(10), dp(10));
            t.setOnClickListener(v -> tab(index));
            t.setFocusable(false); // a tap, or L1 / R1 (else the d-pad's first press landed on the tabs)
            pages.get(i).tab = t;
            tabs.addView(t);
        }
        tabs.addView(MenuRows.text(activity, "R1", 11, 0xFF777777));
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(activity);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabs);
        top.addView(tabScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pause = barButton(pauseText, RuntimeActivity.PAUSE_AMBER);
        quit = barButton("Quit", Color.rgb(255, 140, 120));
        top.addView(pause);
        top.addView(quit);
        root.addView(top);
        View rule = new View(activity);
        rule.setBackgroundColor(0x33FFFFFF);
        root.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        LinearLayout columns = new LinearLayout(activity);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.setPadding(0, dp(4), 0, dp(4));
        left = new LinearLayout(activity);
        left.setOrientation(LinearLayout.VERTICAL);
        right = new LinearLayout(activity);
        right.setOrientation(LinearLayout.VERTICAL);
        columns.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        columns.addView(new View(activity), new LinearLayout.LayoutParams(dp(16), 1));
        columns.addView(right, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        scroll = new ScrollView(activity);
        scroll.addView(columns);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        View rule2 = new View(activity);
        rule2.setBackgroundColor(0x33FFFFFF);
        root.addView(rule2, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        LinearLayout bottom = new LinearLayout(activity);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(4), dp(4), 0, 0);
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(hintLine);
        keysLine = MenuRows.text(activity, KEYS, 11, 0xFF777777);
        texts.addView(keysLine);
        bottom.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        cancel = barButton("Cancel", 0xFFDDDDDD);
        apply = barButton("Apply", MenuRows.AMBER);
        bottom.addView(cancel);
        bottom.addView(apply);
        root.addView(bottom);

        dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        dialog.setContentView(root);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            android.util.DisplayMetrics m = activity.getResources().getDisplayMetrics();
            window.setLayout(Math.round(m.widthPixels * 0.96f), Math.round(m.heightPixels * 0.94f));
            // The game's full screen kept while the menu is open.
            window.getDecorView().setSystemUiVisibility(activity.getWindow().getDecorView().getSystemUiVisibility());
        }
        dialog.setOnDismissListener(d -> { if (onDismissed != null) onDismissed.run(); });
        pause.setOnClickListener(v -> { dialog.dismiss(); if (onPause != null) onPause.run(); });
        quit.setOnClickListener(v -> { dialog.dismiss(); if (onQuit != null) onQuit.run(); });
        cancel.setOnClickListener(v -> dialog.cancel());
        apply.setOnClickListener(v -> { dialog.dismiss(); if (onApply != null) onApply.run(); });

        // The controller: L1 / R1 the tabs, Start applies, confirm chooses or uses the focused row, back leaves a
        // chosen row, else closes; the d-pad moves (and changes a chosen row with left / right).
        final int confirmKey = swapConfirm ? KeyEvent.KEYCODE_BUTTON_B : KeyEvent.KEYCODE_BUTTON_A;
        final int backKey = swapConfirm ? KeyEvent.KEYCODE_BUTTON_A : KeyEvent.KEYCODE_BUTTON_B;
        dialog.setOnKeyListener((d, code, e) -> {
            int dx = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
            int dy = code == KeyEvent.KEYCODE_DPAD_UP ? -1 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            boolean back = code == backKey || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_MODE;
            boolean ours = dx != 0 || dy != 0 || back || code == confirmKey || code == KeyEvent.KEYCODE_BUTTON_L1
                || code == KeyEvent.KEYCODE_BUTTON_R1 || code == KeyEvent.KEYCODE_BUTTON_START;
            if (!ours) return false;
            if (e.getAction() != KeyEvent.ACTION_DOWN) {
                // Back's release closes (as Android's own dialogs do on the release); confirm's release does nothing.
                if (back && e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled() && e.getRepeatCount() == 0
                        && backPending) {
                    backPending = false;
                    if (editing != null) edit(null); else dialog.cancel();
                }
                return true;
            }
            if (dx != 0 || dy != 0) {
                if (editing != null && dx != 0) { editing.step(dx); return true; } // held: repeats
                if (editing != null) edit(null);
                move(dx, dy);
                return true;
            }
            if (e.getRepeatCount() != 0) return true;
            if (back) { backPending = true; return true; }
            if (code == KeyEvent.KEYCODE_BUTTON_L1) { edit(null); tab(current - 1); return true; }
            if (code == KeyEvent.KEYCODE_BUTTON_R1) { edit(null); tab(current + 1); return true; }
            if (code == KeyEvent.KEYCODE_BUTTON_START) { edit(null); apply.performClick(); return true; }
            // confirm
            if (editing != null) { edit(null); return true; }
            View f = dialog.getCurrentFocus();
            if (f == null || !usable(f)) { move(0, 0); return true; }
            if (f instanceof MenuRows.Choice) edit((MenuRows.Choice) f);
            else f.performClick();
            return true;
        });

        tab(0);
        dialog.show();
        // The first row highlighted as the menu opens: the window starts in touch mode, which only a focused window can
        // leave, so once it has focus.
        View first = firstRow();
        if (first != null) first.requestFocus();
        if (window != null) {
            final android.view.ViewTreeObserver.OnWindowFocusChangeListener[] once = {null};
            once[0] = has -> {
                if (!has) return;
                window.getDecorView().getViewTreeObserver().removeOnWindowFocusChangeListener(once[0]);
                View f = dialog.getCurrentFocus();
                View row = f != null && usable(f) ? f : firstRow();
                if (row != null) row.requestFocusFromTouch();
            };
            window.getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(once[0]);
        }
    }

    /**
     * A shown yes / no dialog the menu leads to (Quit's "Exit the game?", the restart offer) with the menu's buttons: the
     * confirm button (the lower face button; the right one if A and B are swapped in Controller buttons) chooses its
     * positive button, the back button its negative one. Android's own handling depends on which button has focus, and
     * nothing has it while the window is in touch mode (the Dark Souls III port's Quit wanted the right button).
     */
    static void padButtons(android.app.AlertDialog dialog, boolean swapConfirm) {
        final int confirmKey = swapConfirm ? KeyEvent.KEYCODE_BUTTON_B : KeyEvent.KEYCODE_BUTTON_A;
        final int backKey = swapConfirm ? KeyEvent.KEYCODE_BUTTON_A : KeyEvent.KEYCODE_BUTTON_B;
        dialog.setOnKeyListener((d, code, e) -> {
            if (code != confirmKey && code != backKey) return false;
            if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) {
                if (code == confirmKey) dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
                else dialog.cancel();
            }
            return true;
        });
        View positive = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setFocusableInTouchMode(true);
            positive.requestFocus();
        }
    }

    /** Back pressed in the menu (its release closes the menu or leaves a chosen row). */
    private boolean backPending;
}
