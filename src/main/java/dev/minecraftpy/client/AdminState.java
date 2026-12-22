package dev.minecraftpy.client;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.minecraftpy.net.C2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

/** Shared state of the isometric "server admin" camera rig. */
public final class AdminState {
    private static final Gson GSON = new Gson();

    public static boolean active;
    /** Entity id of the worker whose point of view is shown, or -1 for the isometric view. */
    public static int followId = -1;
    /** Set once the camera has been centred on the unlocked chunk(s). */
    public static boolean centered;
    /** True in a Developer world: the admin view is always on and Esc opens the pause menu instead of leaving. */
    public static boolean developer;
    /** Whether an NpcError stops the running script (client copy of the server option; default off). */
    public static boolean stopOnError = false;
    /** The world point at the centre of the screen. */
    public static double fx, fy, fz;
    public static float yaw = 45f, targetYaw = 45f;
    public static final float PITCH = 35.264f; // true isometric
    /** Half the visible height in blocks (smaller = zoomed in). */
    public static float zoom = 11f;
    /** Where on screen (0..1) the focus point sits: the free area between the roster and the editor dock. */
    public static float centerX = 0.5f, centerY = 0.5f;
    /** How many blocks nearer than the focus point still get drawn (the "cutaway"). */
    public static float cut = 119f;
    public static final double DIST = 120.0;

    /** Bumped every frame so cached projection matrices are rebuilt. */
    public static long version;

    private static CameraType prevCameraType;

    private AdminState() {}

    public static float near() {
        return (float) Math.max(0.05, DIST - cut);
    }

    public static float far() {
        return (float) (DIST + 160.0);
    }

    public static double[] forward() {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(PITCH);
        return new double[]{-Math.sin(yr) * Math.cos(pr), -Math.sin(pr), Math.cos(yr) * Math.cos(pr)};
    }

    public static double[] camPos() {
        double[] f = forward();
        return new double[]{fx - f[0] * DIST, fy - f[1] * DIST, fz - f[2] * DIST};
    }

    /** Pan relative to the current view direction. */
    public static void pan(double forwardAmt, double rightAmt) {
        double yr = Math.toRadians(yaw);
        fx += -Math.sin(yr) * forwardAmt - Math.cos(yr) * rightAmt;
        fz += Math.cos(yr) * forwardAmt - Math.sin(yr) * rightAmt;
        clampToTerritory();
    }

    /** Centre on the unlocked territory once it is known. */
    public static void recentre() {
        int[] b = ClientData.bounds();
        if (b == null || centered) return;
        fx = (b[0] + b[2]) / 2.0;
        fz = (b[1] + b[3]) / 2.0;
        centered = true;
    }

    /** Keeps the camera over the unlocked chunks (only they are rendered). */
    public static void clampToTerritory() {
        int[] b = ClientData.bounds();
        if (b == null) return;
        fx = Math.max(b[0] - 2, Math.min(b[2] + 2, fx));
        fz = Math.max(b[1] - 2, Math.min(b[3] + 2, fz));
    }

    /** World point -> GUI-scaled screen coordinates under the orthographic camera. */
    public static double[] project(double x, double y, double z, int w, int h) {
        double[] c = camPos();
        double rx = x - c[0], ry = y - c[1], rz = z - c[2];
        double yr = Math.toRadians(yaw);
        double[] f = forward();
        double[] r = {-Math.cos(yr), 0, -Math.sin(yr)};
        double[] u = {r[1] * f[2] - r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1] - r[1] * f[0]};
        double sx = rx * r[0] + ry * r[1] + rz * r[2];
        double sy = rx * u[0] + ry * u[1] + rz * u[2];
        double halfH = zoom, halfW = zoom * (double) w / h;
        return new double[]{w * (double) centerX + sx / halfW * (w / 2.0), h * (double) centerY - sy / halfH * (h / 2.0)};
    }

    /** The view ray under a GUI-scaled screen point: {origin, direction} (inverse of {@link #project}). */
    public static double[][] ray(double px, double py, int w, int h) {
        double yr = Math.toRadians(yaw);
        double[] f = forward();
        double[] r = {-Math.cos(yr), 0, -Math.sin(yr)};
        double[] u = {r[1] * f[2] - r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1] - r[1] * f[0]};
        double halfH = zoom, halfW = zoom * (double) w / h;
        double sx = (px - w * (double) centerX) / (w / 2.0) * halfW;
        double sy = -(py - h * (double) centerY) / (h / 2.0) * halfH;
        double[] c = camPos();
        return new double[][]{{c[0] + r[0] * sx + u[0] * sy, c[1] + r[1] * sx + u[1] * sy, c[2] + r[2] * sx + u[2] * sy}, f};
    }

    public static void send(JsonObject o) {
        ClientPlayNetworking.send(new C2SPayload(GSON.toJson(o)));
    }

    public static void enter(Minecraft mc) {
        if (mc.player == null) return;
        if (active) {
            mc.gui.setScreen(new AdminScreen());
            return;
        }
        active = true;
        fx = mc.player.getX();
        fy = Math.floor(mc.player.getY());
        fz = mc.player.getZ();
        centered = false;
        recentre();
        prevCameraType = mc.options.getCameraType();
        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK); // also hides the first-person hand
        JsonObject o = new JsonObject();
        o.addProperty("t", "mode");
        o.addProperty("on", true);
        send(o);
        mc.gui.setScreen(new AdminScreen());
    }

    public static void exit(Minecraft mc) {
        if (!active) return;
        reset(mc);
        JsonObject o = new JsonObject();
        o.addProperty("t", "mode");
        o.addProperty("on", false);
        send(o);
        mc.gui.setScreen(null);
    }

    /** Restore client options without talking to the server (also used on disconnect). */
    public static void reset(Minecraft mc) {
        if (!active) return;
        active = false;
        if (prevCameraType != null) mc.options.setCameraType(prevCameraType);
    }
}
