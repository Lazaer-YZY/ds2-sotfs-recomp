// Adapted from Lost Odyssey Recomp (GPL-3.0).
package com.ds2recomp.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

/** Local touch controls layered over SDL's surface; physical pads stay in SDL. */
final class TouchControlsView extends View {
    private static final long CONTROLLER_POLL_MS = 1000;
    /** CTRL -> Capture one frame: seconds after the dialog closes (time to get back into the game). */
    private static final int FRAME_CAPTURE_DELAY_S = 5;
    private static final int UP = 0x0001, DOWN = 0x0002, LEFT = 0x0004, RIGHT = 0x0008;
    private static final int START = 0x0010, BACK = 0x0020;
    private static final int L3 = 0x0040, R3 = 0x0080;
    private static final int LB = 0x0100, RB = 0x0200;
    private static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    private static final String[] NAMES = {
        "LEFT STICK", "RIGHT STICK", "D-PAD", "A", "B", "X", "Y",
        "L3", "R3", "LB", "LT", "BACK", "START", "RT", "RB"
    };

    private static final class Pointer {
        final int element;
        float x, y;

        Pointer(int element, float x, float y) {
            this.element = element;
            this.x = x;
            this.y = y;
        }
    }

    private final RuntimeActivity activity;
    private final SharedPreferences preferences;
    private final InputManager inputManager;
    private final TouchControllerVisibility visibility;
    private final Handler controllerHandler = new Handler(Looper.getMainLooper());
    private final Runnable controllerPoll = new Runnable() {
        @Override public void run() {
            if (!hostResumed || !isAttachedToWindow()) return;
            refreshControllers();
            controllerHandler.postDelayed(this, CONTROLLER_POLL_MS);
        }
    };
    private final InputManager.InputDeviceListener deviceListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int deviceId) { refreshControllers(); }
        @Override public void onInputDeviceRemoved(int deviceId) { refreshControllers(); }
        @Override public void onInputDeviceChanged(int deviceId) { refreshControllers(); }
    };
    private final TouchCtrlHandle ctrl = new TouchCtrlHandle();
    private final Runnable ctrlWake = this::invalidate;
    private long ctrlWakeAt = -1;
    private boolean settingsDialogOpen, settingsPointerRestores;
    private final SparseArray<Pointer> pointers = new SparseArray<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private TouchControlLayout layout, draft;
    private MenuRows.Toggle settingsToggle;
    private boolean settingsChoiceEdited, syncingSettingsToggle;
    private boolean editing, customLayout, hostResumed, deviceListenerRegistered;
    private int settingsPointer = -1, dragPointer = -1, toolbarPointer = -1;
    private int selected = -1, toolbarPressed = -1;
    private float dragOffsetX, dragOffsetY, baseUnit;
    private int shownButtons, shownLt, shownRt, shownLx, shownLy, shownRx, shownRy;

    // Drag to look (CTRL -> "Drag on the screen to move the camera", off by default: the right stick stays; the
    // owner, 2026-11-21). A touch on the right part of the screen, away from the controls, turns the camera: the
    // finger's speed becomes a right-stick deflection, sampled once per display frame (onLookTick), so the camera
    // stops when the finger stops.
    /** Touches that start left of this share of the width never look (the left stick's side). */
    private static final float LOOK_MIN_X = .35f;
    /**
     * Finger speed (units per second) that gives a full deflection at 100 % camera drag speed. DS2 turns the camera
     * about 120 degrees/s at full deflection (a full turn in ~3 s on the Thor) and ~13 degrees/s at 0.43 (pad.sh: a
     * Majula 360 in 27.3 s), roughly linear past its dead zone: a drag across the Thor's screen (14 units) at 8
     * units/s turns the camera about 200 degrees.
     */
    private static final float LOOK_FULL_RATE = 8f;
    /** Slower than this (units per second) counts as a still finger. */
    private static final float LOOK_MIN_RATE = .35f;
    /** Smallest deflection sent while the finger moves: just past the game's own dead zone (~0.35, pad.sh). */
    private static final float LOOK_FLOOR = .36f;
    /** A drag axis slower than this share of the other one is left out (a sideways drag does not tilt the view). */
    private static final float LOOK_MINOR_AXIS = .35f;
    private boolean lookDrag;
    private float lookSpeed = 1f;
    private int lookPointer = -1;
    private float lookLastX, lookLastY, lookAccX, lookAccY, lookVelX, lookVelY;
    private long lookTickNanos;
    private boolean lookTickPosted;
    private final Runnable lookTick = this::onLookTick;

    TouchControlsView(RuntimeActivity activity) {
        super(activity);
        this.activity = activity;
        preferences = activity.getSharedPreferences("touch_controls", Context.MODE_PRIVATE);
        visibility = new TouchControllerVisibility(preferences.getBoolean("enabled", true));
        inputManager = (InputManager) activity.getSystemService(Context.INPUT_SERVICE);
        customLayout = preferences.getInt("layout_version", 0) == 1;
        long now = SystemClock.uptimeMillis();
        ctrl.reset(now);
        ctrl.setEnabled(preferences.getBoolean("ctrl_auto_hide", true), now);
        ctrl.setHideAll(preferences.getBoolean("hide_all", false), now);
        ctrl.setHideAfterStart(preferences.getBoolean("ctrl_hide_after_start", false), now);
        lookDrag = preferences.getBoolean("look_drag", false);
        lookSpeed = bounded(preferences.getFloat("look_speed", 1f), .25f, 3f, 1f);
        setClickable(true);
        setContentDescription("Touch controller settings");
    }

    private void refreshControllers() {
        int controllers = 0;
        if (inputManager != null) {
            for (int deviceId : inputManager.getInputDeviceIds()) {
                InputDevice device = inputManager.getInputDevice(deviceId);
                if (device == null || device.isVirtual()) continue;
                int sources = device.getSources();
                if ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                    ++controllers;
                }
            }
        }
        if (RuntimeActivity.nativeHasConnectedController()) controllers = Math.max(controllers, 1);
        if (!visibility.setControllerCount(controllers)) return;
        clearTouches();
        if (settingsToggle != null && !settingsChoiceEdited) {
            syncingSettingsToggle = true;
            settingsToggle.setChecked(visibility.visible());
            syncingSettingsToggle = false;
        }
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startControllerWatch();
    }

    private void startControllerWatch() {
        if (!hostResumed || !isAttachedToWindow()) return;
        if (inputManager != null && !deviceListenerRegistered) {
            inputManager.registerInputDeviceListener(deviceListener, controllerHandler);
            deviceListenerRegistered = true;
        }
        refreshControllers();
        controllerHandler.removeCallbacks(controllerPoll);
        controllerHandler.postDelayed(controllerPoll, CONTROLLER_POLL_MS);
    }

    private void stopControllerWatch() {
        controllerHandler.removeCallbacks(controllerPoll);
        if (inputManager != null && deviceListenerRegistered) {
            inputManager.unregisterInputDeviceListener(deviceListener);
            deviceListenerRegistered = false;
        }
    }

    void onHostResume() {
        hostResumed = true;
        // Back from a CTRL page or another app: show CTRL again, retract later.
        ctrl.reset(SystemClock.uptimeMillis());
        invalidate();
        startControllerWatch();
    }

    void onHostPause() {
        hostResumed = false;
        stopControllerWatch();
        cancelCtrlWake();
        clearTouches();
    }

    /** System bars and Android Back restore only CTRL, never the hidden gamepad. */
    void revealCtrl() {
        ctrl.activity(SystemClock.uptimeMillis());
        invalidate();
    }

    /** CTRL removed by "Hide the CTRL button 30 s after the start": Android Back opens Settings instead. */
    boolean ctrlGone() { return ctrl.gone(SystemClock.uptimeMillis()); }

    /** Android Back while CTRL is gone: the Settings dialog, unless it or the layout editor is already open. */
    void openSettingsFromBack() {
        if (settingsDialogOpen || editing) return;
        showSettings();
    }

    private boolean controlsVisible() {
        return !ctrl.hideAll() && visibility.visible();
    }

    boolean hidesAllControls() { return ctrl.hideAll(); }

    private static float bounded(float value, float minimum, float maximum,
                                 float fallback) {
        return Float.isFinite(value) ? Math.max(minimum, Math.min(maximum, value))
            : fallback;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width <= 0 || height <= 0) return;
        baseUnit = Math.min(width * .0715f, height * .1625f);
        float size = bounded(preferences.getFloat("size", 1f),
                             TouchControlLayout.MIN_SIZE,
                             TouchControlLayout.MAX_SIZE, 1f);
        float opacity = bounded(preferences.getFloat("opacity", 1f),
                                TouchControlLayout.MIN_OPACITY,
                                TouchControlLayout.MAX_OPACITY, 1f);
        TouchControlLayout fresh = TouchControlLayout.defaults(
            width, height, baseUnit * size);
        fresh.size = size;
        fresh.opacity = opacity;
        if (customLayout) {
            for (int id = 0; id < TouchControlLayout.COUNT; ++id) {
                float storedX = preferences.getFloat("x_" + id, fresh.x[id]);
                float storedY = preferences.getFloat("y_" + id, fresh.y[id]);
                if (Float.isFinite(storedX)) fresh.x[id] = storedX;
                if (Float.isFinite(storedY)) fresh.y[id] = storedY;
                fresh.scale[id] = TouchControlLayout.clampScale(preferences.getFloat("scale_" + id, 1f));
                fresh.visible[id] = preferences.getBoolean("visible_" + id, true);
            }
            float ctrlX = preferences.getFloat("ctrl_x", fresh.ctrlX);
            float ctrlY = preferences.getFloat("ctrl_y", fresh.ctrlY);
            if (Float.isFinite(ctrlX)) fresh.ctrlX = ctrlX;
            if (Float.isFinite(ctrlY)) fresh.ctrlY = ctrlY;
        }
        layout = fresh;
        layout.clampAll(width, height, baseUnit * layout.size, 0f);
        if (draft != null) draft.clampAll(width, height, baseUnit * draft.size,
                                          editorReservedBottom());
        clearTouches();
    }

    /**
     * The editor's toolbar sits in the middle band, which the default layout leaves free, so no strip is reserved for
     * it: entering the editor (and SAVE) never moves controls (with a bottom toolbar the clamp pushed L3, R3 and the
     * d-pad up, and SAVE kept them there). Its buttons win touches over a control dragged under them.
     */
    private static final float TOOLBAR_Y = .47f, TOOLBAR_LABEL_Y = .385f;
    private float editorReservedBottom() { return 0f; }
    private TouchControlLayout activeLayout() { return editing ? draft : layout; }
    private float unit() { return baseUnit * activeLayout().size; }
    private float px(int id) { return activeLayout().pixelX(id, getWidth()); }
    private float py(int id) { return activeLayout().pixelY(id, getHeight()); }
    private float settingX() { return activeLayout().ctrlX * getWidth(); }
    private float settingY() { return activeLayout().ctrlY * getHeight(); }
    private float settingRadius() { return unit() * .45f; }
    /** A mouse button press that went to CTRL (its release is consumed too). */
    private boolean mouseOnCtrl;

    private boolean onMouseClick(MotionEvent event) {
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_DOWN) {
            boolean ours = mouseOnCtrl;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) mouseOnCtrl = false;
            return ours;
        }
        if (layout == null || editing || settingsDialogOpen) return false;
        float x = event.getX(), y = event.getY();
        long now = SystemClock.uptimeMillis();
        layoutCtrl(now);
        boolean onTab = ctrl.retracted() && ctrl.hitTab(x, y);
        if (!ctrl.visible(now) || !(onTab || (!ctrl.retracted() && onCtrl(x, y)))) return false;
        mouseOnCtrl = true;
        ctrl.activity(now);
        syncCtrlPin();
        showSettings();
        return true;
    }

    /**
     * The controller shortcut (Back + Start held for a second, issue #35): the settings, as CTRL opens them. Does
     * nothing while they or the layout editor are open.
     */
    void openSettingsFromController() {
        if (settingsDialogOpen || editing) return;
        ctrl.activity(SystemClock.uptimeMillis());
        showSettings();
    }

    private boolean onCtrl(float x, float y) {
        return near(x, y, settingX(), settingY(), unit() * TouchControlLayout.CTRL_HIT_RADIUS);
    }

    /** Lays out CTRL for the current slide progress (see TouchCtrlHandle). */
    private float layoutCtrl(long now) {
        float progress = ctrl.progress(now);
        // The retracted tab sits at the physical screen edge: the system bars are
        // hidden in the game, so the layout's status-bar strip is not reserved here.
        ctrl.layout(settingX(), settingY(), settingRadius(), getWidth(), getHeight(),
                    48f * getResources().getDisplayMetrics().density, 0f, progress);
        return progress;
    }

    private void syncCtrlPin() {
        ctrl.setPinned(editing || settingsDialogOpen || settingsPointer != -1,
                       SystemClock.uptimeMillis());
        invalidate();
    }

    private void cancelCtrlWake() {
        controllerHandler.removeCallbacks(ctrlWake);
        ctrlWakeAt = -1;
    }

    private void scheduleCtrlWake(long now) {
        long wait = ctrl.nextWakeMs(now);
        if (wait == 0) {
            postInvalidateOnAnimation();
        } else if (wait > 0 && hostResumed) {
            long at = now + wait;
            if (at == ctrlWakeAt) return;
            controllerHandler.removeCallbacks(ctrlWake);
            controllerHandler.postAtTime(ctrlWake, at);
            ctrlWakeAt = at;
        }
    }

    private static boolean near(float x, float y, float cx, float cy, float radius) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= radius * radius;
    }

    /** The unit of one control: the overall size times its own (Edit layout's - / +). */
    private float elementUnit(int id) { return unit() * activeLayout().scale[id]; }

    /** How far (x, y) is into control {@code id}'s touch area: below 1 inside, 0 at its centre. */
    private float hitDistance(int id, float x, float y) {
        float unit = elementUnit(id);
        float dx = (x - px(id)) / (TouchControlLayout.hitHalfWidth(id) * unit);
        float dy = (y - py(id)) / (TouchControlLayout.hitHalfHeight(id) * unit);
        if (TouchControlLayout.isRect(id)) {
            float edge = Math.max(Math.abs(dx), Math.abs(dy));
            return edge * edge;
        }
        return dx * dx + dy * dy;
    }

    private boolean hit(int id, float x, float y) {
        return hitDistance(id, x, y) <= 1f;
    }

    private int elementAt(float x, float y, boolean includeHidden) {
        int best = -1;
        float bestDistance = Float.POSITIVE_INFINITY;
        for (int id = 0; id < TouchControlLayout.COUNT; ++id) {
            if (!includeHidden && !activeLayout().visible[id]) continue;
            float distance = hitDistance(id, x, y);
            if (distance <= 1f && distance < bestDistance) {
                best = id;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static int stick(float value) {
        if (Math.abs(value) < .12f) return 0;
        return Math.round(Math.max(-1f, Math.min(1f, value)) * 32767f);
    }

    private static int buttonMask(int element) {
        switch (element) {
            case TouchControlLayout.A: return A;
            case TouchControlLayout.B: return B;
            case TouchControlLayout.X: return X;
            case TouchControlLayout.Y: return Y;
            case TouchControlLayout.L3: return L3;
            case TouchControlLayout.R3: return R3;
            case TouchControlLayout.LB: return LB;
            case TouchControlLayout.RB: return RB;
            case TouchControlLayout.BACK: return BACK;
            case TouchControlLayout.START: return START;
            default: return 0;
        }
    }

    private void publish() {
        int buttons = 0, lt = 0, rt = 0, lx = 0, ly = 0, rx = 0, ry = 0;
        boolean leftAssigned = false, rightAssigned = false;
        if (controlsVisible() && !editing && layout != null && baseUnit > 0f) {
            for (int i = 0; i < pointers.size(); ++i) {
                Pointer pointer = pointers.valueAt(i);
                int id = pointer.element;
                if (!layout.visible[id]) continue;
                float unit = elementUnit(id);
                if (id == TouchControlLayout.LEFT_STICK && !leftAssigned) {
                    float dx = (pointer.x - px(id)) / unit;
                    float dy = (py(id) - pointer.y) / unit;
                    float length = (float) Math.hypot(dx, dy);
                    if (length > 1f) { dx /= length; dy /= length; }
                    lx = stick(dx); ly = stick(dy); leftAssigned = true;
                } else if (id == TouchControlLayout.RIGHT_STICK && !rightAssigned) {
                    float dx = (pointer.x - px(id)) / unit;
                    float dy = (py(id) - pointer.y) / unit;
                    float length = (float) Math.hypot(dx, dy);
                    if (length > 1f) { dx /= length; dy /= length; }
                    rx = stick(dx); ry = stick(dy); rightAssigned = true;
                } else if (id == TouchControlLayout.DPAD) {
                    // One direction at a time, the one the finger is furthest towards: DS2 gives each d-pad
                    // direction its own item slot, and a press between two squares must not cycle both.
                    float dx = (pointer.x - px(id)) / unit;
                    float dy = (pointer.y - py(id)) / unit;
                    if (Math.max(Math.abs(dx), Math.abs(dy)) >= .25f) {
                        if (Math.abs(dx) > Math.abs(dy)) buttons |= dx < 0f ? LEFT : RIGHT;
                        else buttons |= dy < 0f ? UP : DOWN;
                    }
                } else if (hit(id, pointer.x, pointer.y)) {
                    if (id == TouchControlLayout.LT) lt = 255;
                    else if (id == TouchControlLayout.RT) rt = 255;
                    else buttons |= buttonMask(id);
                }
            }
            if (!rightAssigned && lookPointer != -1) {
                // Like a mouse: a drag to the right turns right, a drag up looks up (stick up). Per axis, because
                // the game's dead zone is per axis (on the Thor 0.30 right + 0.30 up did not turn the camera, 0.45
                // right did); a much slower second axis is dropped so a sideways drag stays level.
                float speedX = Math.abs(lookVelX), speedY = Math.abs(lookVelY);
                if (speedY < speedX * LOOK_MINOR_AXIS) speedY = 0f;
                if (speedX < speedY * LOOK_MINOR_AXIS) speedX = 0f;
                rx = Math.round(Math.signum(lookVelX) * lookDeflection(speedX) * 32767f);
                ry = Math.round(-Math.signum(lookVelY) * lookDeflection(speedY) * 32767f);
            }
        }
        shownButtons = buttons; shownLt = lt; shownRt = rt;
        shownLx = lx; shownLy = ly; shownRx = rx; shownRy = ry;
        RuntimeActivity.nativeSetTouchInput(buttons, lt, rt, lx, ly, rx, ry);
        invalidate();
    }

    /** Stick deflection (0..1) for a finger speed along one axis, in units per second. */
    private float lookDeflection(float speed) {
        if (speed < LOOK_MIN_RATE) return 0f;
        return LOOK_FLOOR + (1f - LOOK_FLOOR) * Math.min(1f, speed * lookSpeed / LOOK_FULL_RATE);
    }

    /**
     * Once per display frame while a look drag is down: the finger's movement since the last frame becomes its speed
     * (units per second, smoothed over about two frames), which publish() turns into a right-stick deflection.
     */
    private void onLookTick() {
        lookTickPosted = false;
        if (lookPointer == -1) {
            lookVelX = lookVelY = 0f;
            return;
        }
        long now = System.nanoTime();
        float seconds = Math.max(1e-3f, (now - lookTickNanos) / 1e9f);
        lookTickNanos = now;
        float unit = Math.max(1f, unit());
        float rateX = lookAccX / unit / seconds, rateY = lookAccY / unit / seconds;
        lookAccX = lookAccY = 0f;
        lookVelX = lookVelX * .5f + rateX * .5f;
        lookVelY = lookVelY * .5f + rateY * .5f;
        publish();
        postLookTick();
    }

    private void postLookTick() {
        if (lookTickPosted || lookPointer == -1) return;
        lookTickPosted = true;
        postOnAnimation(lookTick);
    }

    private void endLook() {
        lookPointer = -1;
        lookAccX = lookAccY = lookVelX = lookVelY = 0f;
    }

    void clearTouches() {
        endLook();
        removeCallbacks(lookTick);
        lookTickPosted = false;
        pointers.clear();
        boolean heldCtrl = settingsPointer != -1;
        settingsPointer = dragPointer = toolbarPointer = -1;
        settingsPointerRestores = false;
        if (heldCtrl) syncCtrlPin();
        toolbarPressed = -1;
        publish();
    }

    private void setControlsEnabled(boolean value) {
        clearTouches();
        boolean previous = visibility.enabledPreference();
        visibility.applyShow(value);
        if (visibility.enabledPreference() != previous)
            preferences.edit().putBoolean("enabled", visibility.enabledPreference()).apply();
        invalidate();
    }

    private void saveLayout() {
        SharedPreferences.Editor editor = preferences.edit().putInt("layout_version", 1);
        for (int id = 0; id < TouchControlLayout.COUNT; ++id) {
            editor.putFloat("x_" + id, layout.x[id]);
            editor.putFloat("y_" + id, layout.y[id]);
            editor.putFloat("scale_" + id, layout.scale[id]);
            editor.putBoolean("visible_" + id, layout.visible[id]);
        }
        editor.putFloat("ctrl_x", layout.ctrlX).putFloat("ctrl_y", layout.ctrlY);
        editor.apply();
        customLayout = true;
    }

    private void applySettings(boolean show, int sizePercent, int opacityPercent,
                               boolean ctrlAutoHide, boolean hideAll, boolean ctrlHideAfterStart) {
        clearTouches();
        ctrl.setEnabled(ctrlAutoHide, SystemClock.uptimeMillis());
        ctrl.setHideAll(hideAll, SystemClock.uptimeMillis());
        // Turned on now: the 30 s count from here (the game started long ago).
        ctrl.setHideAfterStart(ctrlHideAfterStart, SystemClock.uptimeMillis());
        activity.updateSystemBarsBehavior();
        float size = sizePercent / 100f;
        if (!customLayout) layout = TouchControlLayout.defaults(
            getWidth(), getHeight(), baseUnit * size);
        layout.size = size;
        layout.opacity = opacityPercent / 100f;
        layout.clampAll(getWidth(), getHeight(), baseUnit * layout.size, 0f);
        preferences.edit().putFloat("size", layout.size)
            .putFloat("opacity", layout.opacity)
            .putBoolean("ctrl_auto_hide", ctrlAutoHide)
            .putBoolean("hide_all", hideAll)
            .putBoolean("ctrl_hide_after_start", ctrlHideAfterStart).apply();
        setControlsEnabled(show);
    }

    /** " Applies at the next start." after the help of a setting read when the game starts. */
    private static final String NEXT_START = " Applies at the next start.";

    /**
     * The menu (MenuDialog, the layout of the Dark Souls III port's; the owner, 2026-12-09: "improve the menu to look like
     * ds3 ... cleaner and can be used with controller ... renamed menu vs ctrl"): tabs Performance, Image, Controls,
     * Second screen (dual-screen devices), Game, Advanced, each of one-line rows; the settings and what Apply does with
     * them are as before.
     */
    private void showSettings() {
        clearTouches();
        Context strings = activity;
        SharedPreferences render = RuntimeActivity.renderPrefs(activity);
        MenuDialog menu = new MenuDialog(activity, PadRemap.confirmSwapped(render));

        // --- Performance: this GPU's recommended start (DeviceProfile), the frame rate, the overlay, the CPU.
        menu.page("Performance");
        DeviceProfile.Profile gpuProfile = DeviceProfile.current();
        String fps = render.getString("fps", RuntimeActivity.DEFAULT_FPS);
        MenuRows.Choice fpsChoice = menu.choice("Frame rate",
            "30".equals(fps) ? 0 : "40".equals(fps) ? 1 : render.getBoolean("panel120", false) ? 3 : 2,
            "30 is the coolest, as on the Xbox 360. 40 and 60 smooth use the 120 Hz screen mode (from the next start): "
                + "a late frame shows after 25 ms instead of 33.",
            "30 fps", "40 fps", "60 fps", "60 fps smooth");
        // The recommended button: this GPU's resolution and frame rate selected here; Apply keeps them (its row is set
        // up once the resolution row exists, below).
        MenuRows.Action[] recommended = new MenuRows.Action[1];
        Runnable[] useRecommended = new Runnable[1];
        recommended[0] = menu.action("Recommended", gpuProfile.renderHeight + "p · " + gpuProfile.fps + " fps",
            strings.getString(R.string.touch_recommended, gpuProfile.gpu, gpuProfile.renderHeight, gpuProfile.fps)
                + " Selects them; Apply keeps them.", () -> useRecommended[0].run());
        // Performance overlay (fps, 1% low, frame times): applied at once; an Android view over the game, which some
        // phones' display hardware hands to the GPU (issue #2).
        MenuRows.Toggle perfOverlay = menu.toggle("Performance overlay", render.getBoolean("overlay", false),
            strings.getString(R.string.touch_perf_overlay_help));
        // Prime core (on by default since 2026-11-20) and sustained performance mode (issue #34): at once.
        MenuRows.Toggle primeCore = menu.toggle("Fastest CPU core", render.getBoolean("prime", RuntimeActivity.DEFAULT_PRIME),
            strings.getString(R.string.touch_prime_core_help));
        boolean sustainedSupported = RuntimeActivity.sustainedSupported(activity);
        MenuRows.Toggle sustained = menu.toggle("Sustained performance",
            sustainedSupported && render.getBoolean(RuntimeActivity.SUSTAINED, false),
            strings.getString(sustainedSupported ? R.string.touch_sustained_help : R.string.touch_sustained_unsupported));
        sustained.setEnabled(sustainedSupported);

        // --- Image (from the next start, RuntimeActivity.addDisplayArguments; anti-aliasing and depth of field at once).
        menu.page("Image");
        String renderHeight = render.getString("render_height", RuntimeActivity.DEFAULT_RENDER_HEIGHT);
        MenuRows.Choice resolutionChoice = menu.choice("Resolution",
            Math.max(0, java.util.Arrays.asList(RuntimeActivity.RENDER_HEIGHTS).indexOf(renderHeight)),
            "720p is the Xbox 360's. Lower is faster and softer, higher sharper and heavier." + NEXT_START,
            "360p", "432p", "540p", "720p", "900p", "1080p", "1440p");
        // Fill screen (RuntimeActivity.wideWidth), greyed and off where RuntimeActivity.wideSupported says no and on
        // 16:9 displays.
        final boolean wideDisplay = RuntimeActivity.fillableAspect(activity.displayAspect());
        MenuRows.Toggle wide = menu.toggle("Fill screen", render.getBoolean("wide", false),
            (wideDisplay ? "" : "This screen is 16:9. ") + strings.getString(R.string.touch_wide_help) + NEXT_START);
        Runnable syncWide = () -> {
            boolean supported = wideDisplay && RuntimeActivity.wideSupported(
                RuntimeActivity.RENDER_HEIGHTS[resolutionChoice.getSelectedItemPosition()]);
            if (!supported) wide.setChecked(false);
            wide.setEnabled(supported);
        };
        resolutionChoice.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                syncWide.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        syncWide.run();
        useRecommended[0] = () -> {
            fpsChoice.setSelection("30".equals(gpuProfile.fps) ? 0 : "40".equals(gpuProfile.fps) ? 1 : 2);
            resolutionChoice.setSelection(Math.max(0,
                java.util.Arrays.asList(RuntimeActivity.RENDER_HEIGHTS).indexOf(gpuProfile.renderHeight)));
            android.widget.Toast.makeText(activity, strings.getString(R.string.touch_recommended_set),
                android.widget.Toast.LENGTH_SHORT).show();
        };
        MenuRows.Toggle fsr = menu.toggle("FSR 1 upscaling", render.getBoolean("fsr", false),
            "Sharper upscaling (AMD FSR 1). " + strings.getString(R.string.touch_fsr_help) + NEXT_START);
        MenuRows.Toggle aniso = menu.toggle("Anisotropic filtering", render.getBoolean("aniso", true),
            "Sharp textures at an angle (4x). " + strings.getString(R.string.touch_aniso_help) + NEXT_START);
        // Anti-aliasing (RuntimeActivity.aaMode): FXAA on the 3D scene before the game's 2D layer, applied at once.
        final String[] aaModes = { "off", "fxaa", "fxaa_extreme" };
        MenuRows.Choice aaChoice = null;
        if (RuntimeActivity.SHOW_AA) {
            String aa = render.getString("aa", "off");
            aaChoice = menu.choice("Anti-aliasing", "fxaa".equals(aa) ? 1 : "fxaa_extreme".equals(aa) ? 2 : 0,
                "FXAA on the 3D scene; the text stays sharp. Not at 1440p.", "Off", "FXAA", "FXAA strong");
        }
        final MenuRows.Choice aaSpinner = aaChoice;
        // The game's depth of field (off by default: it blurs the character on this renderer and costs frames).
        MenuRows.Toggle depthOfField = menu.toggle("Depth of field", render.getBoolean("dof", false),
            strings.getString(R.string.touch_depth_of_field_help));

        // --- Controls: the touch controls, the Menu button, a physical controller's buttons.
        menu.page("Controls");
        // The old "Hide all touch controls" also hid the gamepad: shown off so Apply keeps it hidden.
        MenuRows.Toggle toggle = menu.toggle("Touch controls", visibility.visible() && !ctrl.hideAll(),
            "With a controller connected they hide on their own; On shows both.");
        settingsChoiceEdited = false;
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (!syncingSettingsToggle) settingsChoiceEdited = true;
        });
        settingsToggle = toggle;
        MenuRows.Slider size = menu.slider("Size", 80, Math.round(layout.size * 100f) - 60, p -> (p + 60) + "%",
            "Of the touch controls and the Menu button.");
        MenuRows.Slider opacity = menu.slider("Opacity", 75, Math.round(layout.opacity * 100f) - 25, p -> (p + 25) + "%",
            "Of the touch controls and the Menu button.");
        // The Menu button (TouchCtrlHandle): always shown, slides into a tab (the default), or removed 30 s after the
        // start with Android Back (or Back + Start on a controller) opening the menu.
        MenuRows.Choice ctrlChoice = menu.choice("Menu button",
            ctrl.hideAfterStart() || ctrl.hideAll() ? 2 : ctrl.enabled() ? 1 : 0,
            "Tab: slides into a small tab when not in use. Removed: gone 30 s after the start; then Back, or Back + Start "
                + "held on a controller, opens this menu.",
            "Always", "Tab", "Removed");
        // Drag to look (off by default; the right stick stays): applied at once.
        MenuRows.Toggle lookDragBox = menu.toggle("Drag to look", lookDrag, strings.getString(R.string.touch_look_drag_help));
        MenuRows.Slider lookSpeedBar = menu.slider("Drag speed", 275, Math.round(lookSpeed * 100f) - 25,
            p -> (p + 25) + "%", "How far the camera turns for a drag.");
        Runnable applyLook = () -> {
            lookDrag = lookDragBox.isChecked();
            lookSpeed = (lookSpeedBar.getProgress() + 25) / 100f;
            preferences.edit().putBoolean("look_drag", lookDrag).putFloat("look_speed", lookSpeed).apply();
        };
        Runnable applyTouch = () -> applySettings(toggle.isChecked(), size.getProgress() + 60, opacity.getProgress() + 25,
            ctrlChoice.getSelectedItemPosition() != 0, false, ctrlChoice.getSelectedItemPosition() == 2);
        // The layout editor: the touch settings applied (so the editor shows them), then the editor.
        menu.action("Edit touch layout", null, "Move, resize or hide each touch control.", () -> {
            applyLook.run();
            applyTouch.run();
            enterEditor();
            menu.dismiss();
        });
        // Physical controller buttons (issue #9): PadRemap's page, applied at once.
        menu.action("Controller buttons", null, "Which game button each controller button presses (A/B swap and more).",
            () -> { menu.dismiss(); PadRemap.show(activity); });

        // --- Second screen (dual-screen devices only, CompanionScreen): the game's HUD on the bottom screen, at once.
        MenuRows.Toggle companionBox = null, companionHideBox = null;
        if (CompanionScreen.available(activity)) {
            menu.page("Second screen");
            companionBox = menu.toggle("Second screen HUD", CompanionScreen.enabled(render),
                strings.getString(R.string.touch_companion_help));
            companionHideBox = menu.toggle("Hide HUD on main screen", CompanionScreen.hideOnMain(render),
                strings.getString(R.string.touch_companion_hide_help));
            final MenuRows.Toggle hideBox = companionHideBox;
            companionBox.setOnCheckedChangeListener((b, checked) -> hideBox.setEnabled(checked));
            companionHideBox.setEnabled(companionBox.isChecked());
        }
        final MenuRows.Toggle companion = companionBox, companionHide = companionHideBox;

        // --- Game: language (from the next start), the game folder, save backups, pause, sound, cheats.
        menu.page("Game");
        String[] languageNames = RuntimeActivity.LANGUAGE_NAMES.clone();
        languageNames[0] = strings.getString(R.string.touch_language_device,
            RuntimeActivity.languageName(RuntimeActivity.deviceLanguageId()));
        MenuRows.Choice language = menu.choice("Language", Math.max(0, java.util.Arrays.asList(RuntimeActivity.LANGUAGE_IDS)
            .indexOf(render.getString("language", RuntimeActivity.DEFAULT_LANGUAGE))),
            "The game's text and voices." + NEXT_START, languageNames);
        MenuRows.Toggle pauseInBackground = menu.toggle("Pause in background",
            render.getBoolean(RuntimeActivity.PAUSE_IN_BACKGROUND, true), strings.getString(R.string.touch_pause_background_help));
        // Larger sound buffer (#53, RuntimeActivity.addDisplayArguments): more sound queued ahead, for phones that crackle.
        MenuRows.Toggle audioBuffer = menu.toggle("Larger sound buffer", render.getBoolean(RuntimeActivity.AUDIO_BUFFER, false),
            "If the sound crackles. " + strings.getString(R.string.touch_audio_buffer_help) + NEXT_START);
        menu.action("Game folder", null, "Where the game's files are; import an ISO.",
            () -> { menu.dismiss(); activity.openGameFolderPage(); });
        // Copies of the save in a folder the player picks, outside the app (SaveBackups; off until a folder is chosen).
        menu.action("Save backups", null, "Copies of your save in a folder you pick; restore one; sync between devices.",
            () -> { menu.dismiss(); activity.openSaveBackupsPage(); });
        // Cheats (the owner, 2026-11-21; ds2_cheats.cpp): applied at once, remembered for the next start.
        menu.heading("Cheats");
        MenuRows.Toggle cheatHp = menu.toggle(strings.getString(R.string.touch_cheat_hp), render.getBoolean("cheat_hp", false), "");
        MenuRows.Toggle cheatStamina = menu.toggle(strings.getString(R.string.touch_cheat_stamina),
            render.getBoolean("cheat_stamina", false), "");
        MenuRows.Toggle cheatWear = menu.toggle(strings.getString(R.string.touch_cheat_wear),
            render.getBoolean("cheat_wear", false), "");
        menu.action(strings.getString(R.string.touch_cheat_add_souls), null, "At once; use it as often as you like.", () -> {
            RuntimeActivity.nativeSetOption("cheat_add_souls", "10000");
            android.widget.Toast.makeText(activity, strings.getString(R.string.touch_cheat_souls_added),
                android.widget.Toast.LENGTH_SHORT).show();
        });

        // --- Advanced: the GPU driver page, logs and reports, then the GPU compatibility (testing) switches.
        menu.page("Advanced");
        if (GpuDriverStore.supported()) {
            GpuDriverStore.Installed driver = GpuDriverStore.selectedDriver(activity);
            menu.action("GPU driver", driver != null ? driver.metadata.name : strings.getString(R.string.touch_gpu_driver_system),
                "Download or switch the GPU driver.", () -> { menu.dismiss(); activity.openGpuDriverPage(); });
        }
        // Diagnostics (the owner, 2026-11-11: off for regular play): read at start.
        MenuRows.Toggle debugLog = menu.toggle("Debug logging", render.getBoolean("debug_log", RuntimeActivity.DEFAULT_DEBUG_LOG),
            strings.getString(R.string.touch_debug_log_help) + NEXT_START);
        // A zip of the game's logs through the system file picker (Android 11+ hides Android/data from file managers).
        menu.action("Save logs", null, "A zip of the game's logs for a bug report.",
            () -> { menu.dismiss(); activity.startLogExport(); });
        // The log zip in Download plus the public repository's issue form, filled in (ProblemReport).
        menu.action("Report a problem", null, "Saves the logs and opens a GitHub issue form, filled in.",
            () -> { menu.dismiss(); ProblemReport.show(activity); });
        // One gameplay frame's render targets, resolves and textures into logs/frame_capture (issues #8 / #18).
        menu.action("Capture one frame", null, strings.getString(R.string.touch_frame_capture_help), () -> {
            menu.dismiss();
            RuntimeActivity.nativeSetOption("frame_capture", String.valueOf(FRAME_CAPTURE_DELAY_S));
            android.widget.Toast.makeText(activity, strings.getString(R.string.frame_capture_started,
                FRAME_CAPTURE_DELAY_S), android.widget.Toast.LENGTH_LONG).show();
        });
        // GPU compatibility (testing): renderer paths for GPUs that draw the game wrongly (issues #8, #11).
        menu.heading("GPU compatibility (testing)");
        String compatNote = " " + strings.getString(R.string.touch_compat_help);
        MenuRows.Toggle compatShortcuts = menu.toggle("Renderer shortcuts off", render.getBoolean("compat_shortcuts", false),
            strings.getString(R.string.touch_compat_shortcuts_help) + compatNote);
        // The 1080p flash bisect switches (2026-11-22): development builds only.
        boolean bisect = BuildConfig.DEBUG;
        String partHelp = strings.getString(R.string.touch_compat_shortcuts_part_help) + NEXT_START;
        String resolvePartHelp = strings.getString(R.string.touch_compat_resolve_part_help) + NEXT_START;
        MenuRows.Toggle compatShortcutsTransfers = !bisect ? null : menu.toggle("Only transfer shortcuts off",
            render.getBoolean("compat_shortcuts_transfers", false), partHelp);
        MenuRows.Toggle compatShortcutsResolves = !bisect ? null : menu.toggle("Only resolve shortcuts off",
            render.getBoolean("compat_shortcuts_resolves", false), partHelp);
        MenuRows.Toggle compatFeedOff = !bisect ? null : menu.toggle("Only resolve feeding off",
            render.getBoolean("compat_feed_off", false), resolvePartHelp);
        MenuRows.Toggle compatLazyOff = !bisect ? null : menu.toggle("Only lazy resolve copies off",
            render.getBoolean("compat_lazy_off", false), resolvePartHelp);
        MenuRows.Toggle compat7e3Off = !bisect ? null : menu.toggle("Only direct HDR resolves off",
            render.getBoolean("compat_7e3_resolve_off", false), resolvePartHelp);
        MenuRows.Toggle compatGpl = menu.toggle("Pipeline libraries off", render.getBoolean("compat_gpl", false),
            strings.getString(R.string.touch_compat_gpl_help) + compatNote);
        MenuRows.Toggle compatDynrender = menu.toggle("Dynamic rendering off", render.getBoolean("compat_dynrender", false),
            strings.getString(R.string.touch_compat_dynrender_help) + compatNote);
        // Turnip's own switches only where Turnip runs (Adreno); elsewhere the stored values stay as they are.
        boolean turnip = GpuDriverStore.vendor() == GpuDriverStore.Vendor.ADRENO;
        final String[] tuModes = { "", "sysmem", "gmem" };
        MenuRows.Choice compatTuMode = null;
        MenuRows.Toggle compatNoUbwc = null, compatTuReserve = null;
        if (turnip) {
            int tuMode = java.util.Arrays.asList(tuModes).indexOf(render.getString("compat_tu_mode", ""));
            // "Auto" names what it means on GPUs where it is sysmem (GpuDriverStore.needsTurnipSysmem).
            GpuDriverStore.Installed selected = GpuDriverStore.selectedDriver(activity);
            boolean autoSysmem = selected != null && GpuDriverStore.isTurnip(selected)
                && GpuDriverStore.needsTurnipSysmem(GpuDriverStore.gpuModel(), selected.metadata);
            compatTuMode = menu.choice("Turnip rendering", Math.max(tuMode, 0),
                "Turnip drivers only. Direct to memory (sysmem) fixes GPU hangs on some Adreno GPUs." + compatNote,
                autoSysmem ? "Auto (sysmem)" : "Auto", "Sysmem", "Tiled (gmem)");
            compatNoUbwc = menu.toggle("Turnip compression off", render.getBoolean("compat_tu_noubwc", false),
                "Turnip drivers only: image compression (UBWC) off." + compatNote);
            compatTuReserve = menu.toggle("Turnip reserved set", render.getBoolean("compat_tu_reserve", false),
                "Turnip drivers only: keeps its reserved descriptor set." + compatNote);
        }
        final MenuRows.Choice compatTuModeChoice = compatTuMode;
        final MenuRows.Toggle compatNoUbwcBox = compatNoUbwc, compatTuReserveBox = compatTuReserve;
        MenuRows.Toggle compatShader = menu.toggle("Shader shortcuts off", render.getBoolean("compat_shader", false),
            strings.getString(R.string.touch_compat_shader_help) + compatNote);
        MenuRows.Toggle compatDecodeBc = menu.toggle("Decode compressed textures", render.getBoolean("compat_decode_bc", false),
            strings.getString(R.string.touch_compat_decode_bc_help) + compatNote);
        MenuRows.Toggle compatHdr = menu.toggle("Smaller HDR scene image", render.getBoolean("compat_hdr_r11g11b10", false),
            strings.getString(R.string.touch_compat_hdr_help) + compatNote);
        // Mali tests: shown on Mali GPUs only (RuntimeActivity.addCompatArgumentsTo applies them only there too).
        boolean mali = GpuDriverStore.vendor() == GpuDriverStore.Vendor.MALI;
        final MenuRows.Toggle maliRelaxed = !mali ? null : menu.toggle("Mali: 16-bit vertex outputs",
            render.getBoolean(RuntimeActivity.MALI_RELAXED_INTERPOLATORS, false),
            strings.getString(R.string.touch_mali_relaxed_interpolators_help) + NEXT_START);
        final MenuRows.Toggle maliNoRobust = !mali ? null : menu.toggle("Mali: buffer range checks off",
            render.getBoolean(RuntimeActivity.MALI_NO_ROBUST, false),
            strings.getString(R.string.touch_mali_no_robust_help) + NEXT_START);
        final MenuRows.Toggle maliTransfers = !mali ? null : menu.toggle("Mali: fewer render target copies",
            render.getBoolean(RuntimeActivity.MALI_TRANSFER_SHORTCUTS, false),
            strings.getString(R.string.touch_mali_transfers_help) + NEXT_START);
        final MenuRows.Toggle maliFixedRate = !mali ? null : menu.toggle("Mali: fixed-rate compression",
            render.getBoolean(RuntimeActivity.MALI_FIXED_RATE, false),
            strings.getString(R.string.touch_mali_fixed_rate_help) + NEXT_START);
        final MenuRows.Toggle maliSkipLoads = !mali ? null : menu.toggle("Mali: skip overwritten loads",
            render.getBoolean(RuntimeActivity.MALI_SKIP_LOADS, false),
            strings.getString(R.string.touch_mali_skip_loads_help) + NEXT_START);

        // Pause (amber) and Quit at the top right (the owner, 2026-11-22 / 26), Apply and Cancel at the bottom.
        menu.setPause(strings.getString(R.string.pause_game).replace(" game", ""), () -> activity.setGamePaused(true));
        menu.setQuit(activity::confirmExit);
        menu.setApply(() -> {
            applyLook.run();
            applyTouch.run();
            final String nextStartBefore = RuntimeActivity.nextStartState(RuntimeActivity.renderPrefs(activity));
            RuntimeActivity.renderPrefs(activity).edit()
                .putBoolean("debug_log", debugLog.isChecked())
                .putBoolean("overlay", perfOverlay.isChecked())
                .putBoolean("dof", depthOfField.isChecked())
                .putString("render_height", RuntimeActivity.RENDER_HEIGHTS[resolutionChoice.getSelectedItemPosition()])
                .putBoolean("fsr", fsr.isChecked())
                .putBoolean("aniso", aniso.isChecked())
                .putBoolean("wide", wide.isChecked())
                .putString("aa", aaSpinner == null ? "off" : aaModes[aaSpinner.getSelectedItemPosition()])
                .putString("language", RuntimeActivity.LANGUAGE_IDS[language.getSelectedItemPosition()])
                .putBoolean("cheat_hp", cheatHp.isChecked())
                .putBoolean(RuntimeActivity.PAUSE_IN_BACKGROUND, pauseInBackground.isChecked())
                .putBoolean(RuntimeActivity.AUDIO_BUFFER, audioBuffer.isChecked())
                .putBoolean("cheat_stamina", cheatStamina.isChecked())
                .putBoolean("cheat_wear", cheatWear.isChecked())
                .putBoolean("compat_shortcuts", compatShortcuts.isChecked())
                .putBoolean("compat_shortcuts_transfers", checked(compatShortcutsTransfers))
                .putBoolean("compat_shortcuts_resolves", checked(compatShortcutsResolves))
                .putBoolean("compat_feed_off", checked(compatFeedOff))
                .putBoolean("compat_lazy_off", checked(compatLazyOff))
                .putBoolean("compat_7e3_resolve_off", checked(compat7e3Off))
                .putBoolean("compat_gpl", compatGpl.isChecked())
                .putBoolean("compat_dynrender", compatDynrender.isChecked())
                .putString("compat_tu_mode", compatTuModeChoice == null ? render.getString("compat_tu_mode", "")
                    : tuModes[compatTuModeChoice.getSelectedItemPosition()])
                .putBoolean("compat_tu_noubwc", compatNoUbwcBox == null ? render.getBoolean("compat_tu_noubwc", false)
                    : compatNoUbwcBox.isChecked())
                .putBoolean("compat_tu_reserve", compatTuReserveBox == null ? render.getBoolean("compat_tu_reserve", false)
                    : compatTuReserveBox.isChecked())
                .putBoolean("compat_shader", compatShader.isChecked())
                .putBoolean("compat_decode_bc", compatDecodeBc.isChecked())
                .putBoolean("compat_hdr_r11g11b10", compatHdr.isChecked())
                .putBoolean(RuntimeActivity.MALI_RELAXED_INTERPOLATORS, maliRelaxed == null
                    ? render.getBoolean(RuntimeActivity.MALI_RELAXED_INTERPOLATORS, false) : maliRelaxed.isChecked())
                .putBoolean(RuntimeActivity.MALI_NO_ROBUST, maliNoRobust == null
                    ? render.getBoolean(RuntimeActivity.MALI_NO_ROBUST, false) : maliNoRobust.isChecked())
                .putBoolean(RuntimeActivity.MALI_TRANSFER_SHORTCUTS, maliTransfers == null
                    ? render.getBoolean(RuntimeActivity.MALI_TRANSFER_SHORTCUTS, false) : maliTransfers.isChecked())
                .putBoolean(RuntimeActivity.MALI_FIXED_RATE, maliFixedRate == null
                    ? render.getBoolean(RuntimeActivity.MALI_FIXED_RATE, false) : maliFixedRate.isChecked())
                .putBoolean(RuntimeActivity.MALI_SKIP_LOADS, maliSkipLoads == null
                    ? render.getBoolean(RuntimeActivity.MALI_SKIP_LOADS, false) : maliSkipLoads.isChecked())
                .putBoolean(RuntimeActivity.SUSTAINED, sustained.isChecked())
                .putBoolean("prime", primeCore.isChecked()).commit();  // on disk before a restart below
            RuntimeActivity.nativeSetOption("cheat_hp", cheatHp.isChecked() ? "1" : "0");
            RuntimeActivity.nativeSetOption("cheat_stamina", cheatStamina.isChecked() ? "1" : "0");
            RuntimeActivity.nativeSetOption("cheat_wear", cheatWear.isChecked() ? "1" : "0");
            RuntimeActivity.nativeSetOption("prime", primeCore.isChecked() ? "1" : "0");
            if (sustainedSupported) activity.setSustainedPerformance(sustained.isChecked());
            activity.setPerfOverlay(perfOverlay.isChecked());
            if (companion != null) activity.applyCompanionSetting(companion.isChecked(), companionHide.isChecked());
            RuntimeActivity.nativeSetOption("dof", depthOfField.isChecked() ? "1" : "0");
            RuntimeActivity.nativeSetOption("aa", aaSpinner == null ? "off" : aaModes[aaSpinner.getSelectedItemPosition()]);
            int rate = fpsChoice.getSelectedItemPosition();
            activity.applyFrameRate(rate == 0 ? "30" : rate == 1 ? "40" : "60", rate == 3);
            if (!nextStartBefore.equals(RuntimeActivity.nextStartState(RuntimeActivity.renderPrefs(activity))))
                activity.offerRestart();
        });
        menu.setOnDismissed(() -> {
            settingsToggle = null;
            settingsChoiceEdited = false;
            settingsDialogOpen = false;
            syncCtrlPin();
        });
        settingsDialogOpen = true;
        syncCtrlPin();
        menu.show();
    }

    /** A toggle's state; false for one the menu does not show in this build. */
    private static boolean checked(MenuRows.Toggle box) {
        return box != null && box.isChecked();
    }

    private void enterEditor() {
        clearTouches();
        draft = layout.copy();
        draft.clampAll(getWidth(), getHeight(), baseUnit * draft.size,
                       editorReservedBottom());
        editing = true;
        selected = -1;
        syncCtrlPin();
        publish();
    }

    private void leaveEditor(boolean save) {
        clearTouches();
        if (save) {
            layout = draft.copy();
            layout.clampAll(getWidth(), getHeight(), baseUnit * layout.size, 0f);
            saveLayout();
        }
        editing = false;
        draft = null;
        selected = -1;
        syncCtrlPin();
        publish();
    }

    private void resetDraft() {
        dragPointer = -1;
        float size = draft.size, opacity = draft.opacity;
        draft = TouchControlLayout.defaults(getWidth(), getHeight(), baseUnit * size);
        draft.size = size;
        draft.opacity = opacity;
        draft.clampAll(getWidth(), getHeight(), baseUnit * size, editorReservedBottom());
        selected = -1;
        invalidate();
    }

    /** Editor toolbar: SAVE, CANCEL, RESET, HIDE / SHOW, smaller, bigger (the selected control). */
    private static final int TOOLBAR_BUTTONS = 6;
    private static float toolbarCenter(int i) { return .28f + i * .088f; }

    private int toolbarAt(float x, float y) {
        if (Math.abs(y - getHeight() * TOOLBAR_Y) > getHeight() * .052f) return -1;
        for (int i = 0; i < TOOLBAR_BUTTONS; ++i) {
            if (Math.abs(x - getWidth() * toolbarCenter(i)) <= getWidth() * .041f)
                return i;
        }
        return -1;
    }

    /** Edit layout's - / +: one step of the selected control's own size, kept on screen. */
    private void scaleSelected(int direction) {
        if (selected < 0 || selected == TouchControlLayout.CTRL) return;
        float next = Math.round((draft.scale[selected] + direction * TouchControlLayout.SCALE_STEP) * 10f) / 10f;
        draft.scale[selected] = TouchControlLayout.clampScale(next);
        draft.move(selected, px(selected), py(selected), getWidth(), getHeight(), unit(), editorReservedBottom());
        invalidate();
    }

    private boolean onEditorTouch(MotionEvent event, int action, int index, int id) {
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = event.getX(index), y = event.getY(index);
            int toolbar = toolbarAt(x, y);
            if (toolbar >= 0) {
                if (toolbarPointer == -1) {
                    toolbarPointer = id;
                    toolbarPressed = toolbar;
                }
            } else if (dragPointer == -1) {
                // CTRL wins overlaps, as it does in play (#253).
                int element = onCtrl(x, y) ? TouchControlLayout.CTRL : elementAt(x, y, true);
                if (element == TouchControlLayout.CTRL) {
                    selected = element;
                    dragPointer = id;
                    dragOffsetX = settingX() - x;
                    dragOffsetY = settingY() - y;
                } else if (element >= 0) {
                    selected = element;
                    dragPointer = id;
                    dragOffsetX = px(element) - x;
                    dragOffsetY = py(element) - y;
                } else {
                    selected = -1;
                }
            }
            invalidate();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (dragPointer != -1) {
                for (int i = 0; i < event.getPointerCount(); ++i) {
                    if (event.getPointerId(i) == dragPointer) {
                        if (selected == TouchControlLayout.CTRL)
                            draft.moveCtrl(event.getX(i) + dragOffsetX,
                                           event.getY(i) + dragOffsetY, getWidth(),
                                           getHeight(), unit(), editorReservedBottom());
                        else
                            draft.move(selected, event.getX(i) + dragOffsetX,
                                       event.getY(i) + dragOffsetY, getWidth(), getHeight(),
                                       unit(), editorReservedBottom());
                        invalidate();
                        break;
                    }
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            if (id == dragPointer) {
                dragPointer = -1;
                // CTRL dropped onto controls: move them clear so CTRL stays hittable.
                if (selected == TouchControlLayout.CTRL) {
                    draft.clampAll(getWidth(), getHeight(), unit(), editorReservedBottom());
                    invalidate();
                }
            }
            if (id == toolbarPointer) {
                int pressed = toolbarPressed;
                toolbarPointer = toolbarPressed = -1;
                if (pressed == toolbarAt(event.getX(index), event.getY(index))) {
                    if (pressed == 0) leaveEditor(true);
                    else if (pressed == 1) leaveEditor(false);
                    else if (pressed == 2) resetDraft();
                    else if (pressed == 3 && selected >= 0
                             && selected != TouchControlLayout.CTRL) {
                        dragPointer = -1;
                        draft.visible[selected] = !draft.visible[selected];
                        invalidate();
                    } else if (pressed == 4) scaleSelected(-1);
                    else if (pressed == 5) scaleSelected(1);
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            dragPointer = toolbarPointer = toolbarPressed = -1;
            return true;
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // A mouse click belongs to SDL's pointer path, not to the virtual pad; only a click on CTRL itself opens the
        // settings (issue #35: in Samsung DeX a mouse is the only pointer, and CTRL could not be opened).
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)
                || event.getToolType(event.getActionIndex()) == MotionEvent.TOOL_TYPE_MOUSE) {
            return onMouseClick(event);
        }
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
                && !event.isFromSource(InputDevice.SOURCE_STYLUS)) return false;
        if (event.getToolType(event.getActionIndex()) == MotionEvent.TOOL_TYPE_MOUSE) return false;
        if (layout == null) return false;
        int action = event.getActionMasked();
        int index = event.getActionIndex();
        int id = event.getPointerId(index);
        if (editing) return onEditorTouch(event, action, index, id);
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = event.getX(index), y = event.getY(index);
            long now = SystemClock.uptimeMillis();
            layoutCtrl(now);
            boolean onTab = ctrl.retracted() && ctrl.hitTab(x, y);
            if (ctrl.visible(now) && settingsPointer == -1 && (onTab
                    || (!ctrl.retracted() && onCtrl(x, y)))) {
                // A touch on the retracted tab only brings CTRL back.
                settingsPointer = id;
                settingsPointerRestores = onTab;
                ctrl.activity(now);
                syncCtrlPin();
                return true;
            }
            if (!controlsVisible()) return action == MotionEvent.ACTION_POINTER_DOWN;
            int element = elementAt(x, y, false);
            if (element < 0) {
                if (lookDrag && lookPointer == -1 && x >= getWidth() * LOOK_MIN_X) {
                    lookPointer = id;
                    lookLastX = x;
                    lookLastY = y;
                    lookAccX = lookAccY = lookVelX = lookVelY = 0f;
                    lookTickNanos = System.nanoTime();
                    postLookTick();
                    return true;
                }
                return action == MotionEvent.ACTION_POINTER_DOWN;
            }
            pointers.put(id, new Pointer(element, x, y));
            publish();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            for (int i = 0; i < event.getPointerCount(); ++i) {
                int pointerId = event.getPointerId(i);
                if (pointerId == lookPointer) {
                    float x = event.getX(i), y = event.getY(i);
                    lookAccX += x - lookLastX;
                    lookAccY += y - lookLastY;
                    lookLastX = x;
                    lookLastY = y;
                    continue;
                }
                Pointer pointer = pointers.get(pointerId);
                if (pointer != null) { pointer.x = event.getX(i); pointer.y = event.getY(i); }
            }
            publish();
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            if (id == lookPointer) endLook();
            pointers.remove(id);
            if (id == settingsPointer) {
                boolean restoring = settingsPointerRestores;
                settingsPointer = -1;
                settingsPointerRestores = false;
                ctrl.activity(SystemClock.uptimeMillis());
                syncCtrlPin();
                if (!restoring && onCtrl(event.getX(index), event.getY(index))) {
                    performClick();
                    showSettings();
                    return true;
                }
            }
            publish();
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            clearTouches();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopControllerWatch();
        cancelCtrlWake();
        clearTouches();
        super.onDetachedFromWindow();
    }

    private void color(int value, float opacity) {
        paint.setColor(Color.argb(Math.round(Color.alpha(value) * opacity),
                                  Color.red(value), Color.green(value), Color.blue(value)));
    }

    private static final int FILL_IDLE = Color.argb(90, 0, 0, 0);
    private static final int FILL_ACTIVE = Color.argb(190, 70, 159, 214);
    private static final int OUTLINE = Color.argb(210, 222, 239, 249);

    /** Xbox 360 face button letter colours, a little softened so they read on the dark fill. */
    private static int labelColor(int id) {
        switch (id) {
            case TouchControlLayout.A: return Color.rgb(120, 205, 90);
            case TouchControlLayout.B: return Color.rgb(240, 100, 85);
            case TouchControlLayout.X: return Color.rgb(90, 160, 240);
            case TouchControlLayout.Y: return Color.rgb(245, 205, 60);
            default: return Color.WHITE;
        }
    }

    private void drawLabel(Canvas canvas, float x, float y, String label, float textSize, boolean bold,
                           int labelColor, float opacity) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(textSize);
        paint.setFakeBoldText(bold);
        color(labelColor, opacity);
        canvas.drawText(label, x, y - (paint.ascent() + paint.descent()) * .5f, paint);
        paint.setFakeBoldText(false);
    }

    private void drawButton(Canvas canvas, float x, float y, float radius,
                            String label, boolean active, float opacity) {
        drawButton(canvas, x, y, radius, label, active, opacity, Color.WHITE);
    }

    private void drawButton(Canvas canvas, float x, float y, float radius,
                            String label, boolean active, float opacity, int labelColor) {
        paint.setStyle(Paint.Style.FILL);
        color(active ? FILL_ACTIVE : FILL_IDLE, opacity);
        canvas.drawCircle(x, y, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, unit() * .015f));
        color(OUTLINE, opacity);
        canvas.drawCircle(x, y, radius, paint);
        drawLabel(canvas, x, y, label, radius * .578f, labelColor != Color.WHITE,
                  active ? Color.WHITE : labelColor, opacity);
    }

    /** A rounded rectangle with a centred label: shoulder buttons, Back and Start, d-pad squares. */
    private void drawRoundRect(Canvas canvas, float x, float y, float halfWidth, float halfHeight, float corner,
                               String label, float textSize, boolean active, float opacity) {
        paint.setStyle(Paint.Style.FILL);
        color(active ? FILL_ACTIVE : FILL_IDLE, opacity);
        canvas.drawRoundRect(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight, corner, corner, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, unit() * .015f));
        color(OUTLINE, opacity);
        canvas.drawRoundRect(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight, corner, corner, paint);
        if (!label.isEmpty()) drawLabel(canvas, x, y, label, textSize, true, Color.WHITE, opacity);
    }

    private final android.graphics.Path arrow = new android.graphics.Path();

    /** One d-pad square with a triangle pointing away from the centre (dirX, dirY: -1, 0 or 1). */
    private void drawDpadSquare(Canvas canvas, float x, float y, float half, int dirX, int dirY,
                                boolean active, float opacity) {
        drawRoundRect(canvas, x, y, half, half, half * .3f, "", 1f, active, opacity);
        float size = half * .48f;
        // Tip towards (dirX, dirY), base across the other axis.
        arrow.reset();
        arrow.moveTo(x + dirX * size, y + dirY * size);
        arrow.lineTo(x - dirX * size * .6f + dirY * size, y - dirY * size * .6f + dirX * size);
        arrow.lineTo(x - dirX * size * .6f - dirY * size, y - dirY * size * .6f - dirX * size);
        arrow.close();
        paint.setStyle(Paint.Style.FILL);
        color(Color.WHITE, opacity);
        canvas.drawPath(arrow, paint);
    }

    private void drawStick(Canvas canvas, float x, float y, float unit, int axisX, int axisY,
                           float opacity) {
        paint.setStyle(Paint.Style.FILL);
        color(Color.argb(72, 0, 0, 0), opacity);
        canvas.drawCircle(x, y, unit, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, unit * .015f));
        color(OUTLINE, opacity);
        canvas.drawCircle(x, y, unit, paint);
        color(Color.argb(92, 222, 239, 249), opacity);
        canvas.drawCircle(x, y, unit * .68f, paint);
        paint.setStyle(Paint.Style.FILL);
        color(axisX != 0 || axisY != 0
            ? Color.argb(220, 70, 159, 214) : Color.argb(180, 175, 185, 191), opacity);
        canvas.drawCircle(x + axisX / 32767f * unit * .55f,
                          y - axisY / 32767f * unit * .55f, unit * .40f, paint);
    }

    private void drawElement(Canvas canvas, int id) {
        TouchControlLayout controls = activeLayout();
        if (!editing && !controls.visible[id]) return;
        float opacity = editing ? (controls.visible[id] ? Math.max(.70f,
            controls.opacity) : .40f) : controls.opacity;
        float x = px(id), y = py(id), unit = elementUnit(id);
        switch (id) {
            case TouchControlLayout.LEFT_STICK:
                drawStick(canvas, x, y, unit, shownLx, shownLy, opacity); break;
            case TouchControlLayout.RIGHT_STICK:
                drawStick(canvas, x, y, unit, shownRx, shownRy, opacity); break;
            case TouchControlLayout.DPAD: {
                float spread = TouchControlLayout.DPAD_SPREAD * unit, half = TouchControlLayout.DPAD_HALF * unit;
                drawDpadSquare(canvas, x, y - spread, half, 0, -1, (shownButtons & UP) != 0, opacity);
                drawDpadSquare(canvas, x, y + spread, half, 0, 1, (shownButtons & DOWN) != 0, opacity);
                drawDpadSquare(canvas, x - spread, y, half, -1, 0, (shownButtons & LEFT) != 0, opacity);
                drawDpadSquare(canvas, x + spread, y, half, 1, 0, (shownButtons & RIGHT) != 0, opacity);
                break;
            }
            case TouchControlLayout.BACK:
            case TouchControlLayout.START:
                drawRoundRect(canvas, x, y, unit * .42f, unit * .22f, unit * .22f, NAMES[id], unit * .20f,
                              (shownButtons & buttonMask(id)) != 0, opacity);
                break;
            case TouchControlLayout.LB:
            case TouchControlLayout.LT:
            case TouchControlLayout.RB:
            case TouchControlLayout.RT: {
                boolean active = id == TouchControlLayout.LT ? shownLt != 0
                    : id == TouchControlLayout.RT ? shownRt != 0
                    : (shownButtons & buttonMask(id)) != 0;
                drawRoundRect(canvas, x, y, unit * .76f, unit * .34f, unit * .16f, NAMES[id], unit * .30f,
                              active, opacity);
                break;
            }
            case TouchControlLayout.L3:
            case TouchControlLayout.R3:
                drawButton(canvas, x, y, unit * .38f, NAMES[id], (shownButtons & buttonMask(id)) != 0, opacity);
                break;
            default:
                drawButton(canvas, x, y, unit * .45f, NAMES[id], (shownButtons & buttonMask(id)) != 0, opacity,
                           labelColor(id));
                break;
        }
        if (editing && id == selected) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(3f, unit * .025f));
            color(Color.argb(230, 255, 195, 67), 1f);
            if (TouchControlLayout.isRect(id)) {
                float halfWidth = TouchControlLayout.hitHalfWidth(id) * unit * 1.08f;
                float halfHeight = TouchControlLayout.hitHalfHeight(id) * unit * 1.15f;
                canvas.drawRoundRect(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight,
                                     unit * .2f, unit * .2f, paint);
            } else {
                canvas.drawCircle(x, y, TouchControlLayout.hitRadius(id) * unit * 1.08f, paint);
            }
        }
    }

    private void drawEditorToolbar(Canvas canvas) {
        boolean ctrlSelected = selected == TouchControlLayout.CTRL;
        String description = selected < 0 ? "Drag a control · tap to select"
            : ctrlSelected ? "MENU · always shown"
            : NAMES[selected] + (draft.visible[selected] ? " · visible" : " · hidden")
                + " · size " + Math.round(draft.scale[selected] * 100f) + "%";
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Math.max(18f, unit() * .16f));
        paint.setFakeBoldText(true);
        color(Color.argb(240, 255, 255, 255), 1f);
        canvas.drawText(description, getWidth() * .5f, getHeight() * TOOLBAR_LABEL_Y, paint);
        for (int i = 0; i < TOOLBAR_BUTTONS; ++i) {
            float x = getWidth() * toolbarCenter(i);
            float y = getHeight() * TOOLBAR_Y;
            float halfWidth = getWidth() * .041f;
            float halfHeight = getHeight() * .045f;
            paint.setStyle(Paint.Style.FILL);
            color(Color.argb(i == toolbarPressed ? 220 : 185, 22, 33, 43), 1f);
            canvas.drawRoundRect(x - halfWidth, y - halfHeight, x + halfWidth,
                                 y + halfHeight, halfHeight * .45f,
                                 halfHeight * .45f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, unit() * .012f));
            color(Color.argb(220, 222, 239, 249), 1f);
            canvas.drawRoundRect(x - halfWidth, y - halfHeight, x + halfWidth,
                                 y + halfHeight, halfHeight * .45f,
                                 halfHeight * .45f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(Math.max(11f * getResources().getDisplayMetrics().density,
                Math.min(unit() * .18f, getWidth() * .019f)));
            paint.setFakeBoldText(true);
            color(Color.WHITE, i >= 3 && (selected < 0 || ctrlSelected) ? .45f : 1f);
            String label = i == 0 ? "SAVE" : i == 1 ? "CANCEL" : i == 2 ? "RESET"
                : i == 4 ? "SIZE −" : i == 5 ? "SIZE +"
                : selected >= 0 && !ctrlSelected && !draft.visible[selected] ? "SHOW" : "HIDE";
            canvas.drawText(label, x, y - (paint.ascent() + paint.descent()) * .5f, paint);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (baseUnit <= 0f || activeLayout() == null) return;
        if (controlsVisible() || editing) {
            for (int id = 0; id < TouchControlLayout.COUNT; ++id) drawElement(canvas, id);
        }
        if (editing) {
            drawEditorCtrl(canvas);
            drawEditorToolbar(canvas);
        } else {
            drawCtrl(canvas);
        }
    }

    private void drawEditorCtrl(Canvas canvas) {
        float x = settingX(), y = settingY();
        drawButton(canvas, x, y, settingRadius(), "MENU", false,
                   Math.max(.70f, draft.opacity));
        if (selected == TouchControlLayout.CTRL) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(3f, unit() * .025f));
            color(Color.argb(230, 255, 195, 67), 1f);
            canvas.drawCircle(x, y, TouchControlLayout.CTRL_HIT_RADIUS * unit() * 1.08f, paint);
        }
    }

    private void drawCtrl(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        if (!ctrl.visible(now)) return;
        float progress = layoutCtrl(now);
        float radius = settingRadius();
        // Follows the layout's opacity slider (#253), fainter as a retracted tab.
        float opacity = layout.opacity * ctrl.opacity;
        boolean active = settingsPointer != -1 && !settingsPointerRestores;
        // The circle slides past the edge; the screen (or, at the top, the
        // status-bar strip) clips what is beyond it.
        canvas.save();
        canvas.clipRect(0f, ctrl.clipTop, getWidth(), getHeight());
        paint.setStyle(Paint.Style.FILL);
        color(active ? Color.argb(190, 70, 159, 214) : Color.argb(90, 0, 0, 0), opacity);
        canvas.drawCircle(ctrl.drawX, ctrl.drawY, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, unit() * .015f));
        color(Color.argb(210, 222, 239, 249), opacity);
        canvas.drawCircle(ctrl.drawX, ctrl.drawY, radius, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(unit() * .26f * ctrl.labelScale);
        paint.setFakeBoldText(progress > .5f);
        color(Color.WHITE, Math.min(1f, opacity * 1.5f));
        float baseline = ctrl.labelY - (paint.ascent() + paint.descent()) * .5f;
        if (ctrl.labelRotation != 0f) {
            canvas.save();
            canvas.rotate(ctrl.labelRotation, ctrl.labelX, ctrl.labelY);
            canvas.drawText("MENU", ctrl.labelX, baseline, paint);
            canvas.restore();
        } else {
            canvas.drawText("MENU", ctrl.labelX, baseline, paint);
        }
        canvas.restore();
        paint.setFakeBoldText(false);
        scheduleCtrlWake(now);
    }
}
