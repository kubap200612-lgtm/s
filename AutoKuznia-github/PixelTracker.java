package pl.creators.autokuznia;

import java.nio.ByteBuffer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/**
 * Wykrywa panel Kuźni i wskaźnik bezpośrednio z obrazu (pikseli) na końcu każdej klatki.
 *
 * Panel: pomarańczowa pozioma linia pod nagłówkiem "KUŹNIA", wyśrodkowana na ekranie,
 * pod nią rząd 9 slotów; pod środkowym slotem pomarańczowe strzałki (cel).
 * Wskaźnik: biała pionowa kreska wysoka na cały rząd slotów.
 */
public final class PixelTracker {

    // --- panel ---
    private boolean panelFound = false;
    private int lineY;        // y linii (od góry ekranu, piksele framebuffera)
    private int panelLeft;
    private int panelRight;
    private long panelCheckedNs = 0L;
    private long panelSeenNs = 0L;

    // --- wskaźnik ---
    private boolean pointerSeen = false;
    private float lastErr = 0f;   // px framebuffera, ujemne = na lewo od środka
    private long lastChangeNs = 0L;
    private float vel = 0f;       // px / ms
    private boolean velValid = false;
    private long pointerSeenNs = 0L;

    private ByteBuffer buf = BufferUtils.createByteBuffer(4 * 4096);

    public boolean panelFound() { return panelFound; }
    public boolean pointerVisible() { return pointerSeen && System.nanoTime() - pointerSeenNs < 300_000_000L; }
    public float lastErr() { return lastErr; }
    public float vel() { return vel; }
    public boolean velValid() { return velValid; }
    public long lastChangeNs() { return lastChangeNs; }
    public long panelSeenNs() { return panelSeenNs; }
    public String panelInfo() {
        return panelFound ? ("y=" + lineY + " x=" + panelLeft + ".." + panelRight) : "nie znaleziono";
    }

    public void reset() {
        panelFound = false;
        pointerSeen = false;
        velValid = false;
        lastChangeNs = 0L;
    }

    public float predict(long nowNs, float msAhead) {
        float age = (nowNs - lastChangeNs) / 1_000_000f;
        return lastErr + vel * (age + msAhead);
    }

    // ------------------------------------------------------------------------------------
    // Wołane na końcu GameRenderer.render (wątek renderowania, po narysowaniu GUI)
    // ------------------------------------------------------------------------------------

    public void onFrameEnd(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return;
        if (!AutoKuzniaClient.shouldScan()) { if (panelFound) reset(); return; }

        Framebuffer fb = mc.getFramebuffer();
        if (fb == null) return;
        int W = fb.textureWidth;
        int H = fb.textureHeight;
        if (W < 100 || H < 100) return;

        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int packBuf = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            if (packBuf != 0) GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fb.fbo);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);

            long now = System.nanoTime();
            if (!panelFound || now - panelCheckedNs > 500_000_000L) {
                panelCheckedNs = now;
                if (locatePanel(W, H)) {
                    panelSeenNs = now;
                } else if (panelFound && now - panelSeenNs > 1_500_000_000L) {
                    panelFound = false;   // panel zniknął
                    pointerSeen = false;
                    velValid = false;
                }
            }
            if (panelFound) scanPointer(W, H, now);
        } catch (Throwable t) {
            AutoKuzniaClient.LOGGER.warn("[AutoKuznia] Błąd odczytu pikseli", t);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            if (packBuf != 0) GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuf);
        }
    }

    // ------------------------------------------------------------------------------------

    private static boolean isOrange(int r, int g, int b) {
        return r > 190 && g > 100 && g < 210 && b < 110 && r - b > 110 && r - g > 25;
    }

    private static boolean isWhite(int r, int g, int b) {
        int mn = Math.min(r, Math.min(g, b));
        int mx = Math.max(r, Math.max(g, b));
        return mn > 195 && mx - mn < 45;
    }

    private ByteBuffer ensure(int pixels) {
        int bytes = pixels * 4;
        if (buf.capacity() < bytes) buf = BufferUtils.createByteBuffer(bytes);
        buf.clear();
        return buf;
    }

    /** Czyta prostokąt; (x, yTop) w układzie od góry ekranu. Wiersz 0 bufora = dolny wiersz prostokąta. */
    private ByteBuffer read(int x, int yTop, int w, int h, int H) {
        ByteBuffer b = ensure(w * h);
        GL11.glReadPixels(x, H - yTop - h, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b);
        return b;
    }

    private boolean locatePanel(int W, int H) {
        int cx = W / 2;
        int maxY = (int) (H * 0.65f);
        // kolumna środkowa (cx-1 .. cx+1)
        ByteBuffer col = read(cx - 1, 0, 3, maxY, H);
        for (int y = 0; y < maxY; y++) {
            boolean orange = false;
            for (int dx = 0; dx < 3 && !orange; dx++) {
                int i = ((maxY - 1 - y) * 3 + dx) * 4;
                orange = isOrange(col.get(i) & 255, col.get(i + 1) & 255, col.get(i + 2) & 255);
            }
            if (!orange) continue;
            if (checkLine(W, H, y)) return true;
        }
        return false;
    }

    /** Sprawdza, czy w wierszu y jest pomarańczowa linia panelu wyśrodkowana na ekranie. */
    private boolean checkLine(int W, int H, int y) {
        int cx = W / 2;
        ByteBuffer row = read(0, y, W, 1, H);
        // rozszerzamy w lewo i prawo od środka (dopuszczamy dziury do 4 px)
        int left = cx, right = cx, gap = 0;
        for (int x = cx; x >= 0; x--) {
            int i = x * 4;
            if (isOrange(row.get(i) & 255, row.get(i + 1) & 255, row.get(i + 2) & 255)) { left = x; gap = 0; }
            else if (++gap > 4) break;
        }
        gap = 0;
        for (int x = cx; x < W; x++) {
            int i = x * 4;
            if (isOrange(row.get(i) & 255, row.get(i + 1) & 255, row.get(i + 2) & 255)) { right = x; gap = 0; }
            else if (++gap > 4) break;
        }
        int len = right - left;
        if (len < 80) return false;
        // linia może być ucięta po prawej przez inne pomarańczowe rzeczy – bierzemy symetrię względem środka
        int half = Math.min(cx - left, right - cx);
        if (half < 40) return false;
        int pw = half * 2;

        // weryfikacja: dolne strzałki celu pod środkowym slotem
        int y0 = y + (int) (pw * 0.08f);
        int y1 = Math.min(H - 1, y + (int) (pw * 0.16f));
        if (y1 <= y0) return false;
        ByteBuffer col = read(cx - 2, y0, 5, y1 - y0, H);
        boolean marker = false;
        for (int i = 0; i < 5 * (y1 - y0) && !marker; i++) {
            int o = i * 4;
            marker = isOrange(col.get(o) & 255, col.get(o + 1) & 255, col.get(o + 2) & 255);
        }
        if (!marker) return false;

        panelFound = true;
        lineY = y;
        panelLeft = cx - half;
        panelRight = cx + half;
        return true;
    }

    private void scanPointer(int W, int H, long now) {
        int pw = panelRight - panelLeft;
        int y0 = lineY + Math.max(2, (int) (pw * 0.025f));
        int y1 = lineY + (int) (pw * 0.105f);
        int h = y1 - y0;
        if (h < 4) return;
        int x0 = Math.max(0, panelLeft);
        int w = Math.min(W, panelRight) - x0;
        if (w < 10) return;

        ByteBuffer b = read(x0, y0, w, h, H);
        int need = (int) Math.ceil(h * 0.6f);
        int bestStart = -1, bestEnd = -1, runStart = -1;
        int maxWidth = Math.max(3, (int) (pw * 0.035f));
        float target = (panelLeft + panelRight) / 2f + KuzniaConfig.targetOffsetPx * guiScale();
        float bestDist = Float.MAX_VALUE;

        for (int x = 0; x <= w; x++) {
            boolean colWhite = false;
            if (x < w) {
                int cnt = 0;
                for (int r = 0; r < h; r++) {
                    int i = (r * w + x) * 4;
                    if (isWhite(b.get(i) & 255, b.get(i + 1) & 255, b.get(i + 2) & 255)) cnt++;
                }
                colWhite = cnt >= need;
            }
            if (colWhite) {
                if (runStart < 0) runStart = x;
            } else if (runStart >= 0) {
                int runEnd = x - 1;
                if (runEnd - runStart + 1 <= maxWidth) {
                    float c = x0 + (runStart + runEnd) / 2f;
                    float d = pointerSeen ? Math.abs(c - target - lastErr) : 0f;
                    if (d < bestDist) { bestDist = d; bestStart = runStart; bestEnd = runEnd; }
                }
                runStart = -1;
            }
        }

        if (bestStart < 0) {
            if (now - pointerSeenNs > 200_000_000L) velValid = false;
            return;
        }
        float err = x0 + (bestStart + bestEnd) / 2f - target;
        pointerSeen = true;
        pointerSeenNs = now;
        panelSeenNs = now;
        measure(err, now);
    }

    private void measure(float err, long now) {
        if (lastChangeNs != 0L && Math.abs(err - lastErr) < 0.5f) return; // bez zmian
        if (lastChangeNs == 0L) {
            lastErr = err; lastChangeNs = now; velValid = false; return;
        }
        float dtMs = (now - lastChangeNs) / 1_000_000f;
        if (dtMs > 200f || dtMs < 1f) {
            velValid = false;
        } else {
            float vNew = (err - lastErr) / dtMs;
            if (velValid && Math.signum(vNew) == Math.signum(vel)) vel = vel * 0.5f + vNew * 0.5f;
            else { vel = vNew; velValid = true; }
        }
        lastErr = err;
        lastChangeNs = now;
    }

    public static float guiScale() {
        return (float) MinecraftClient.getInstance().getWindow().getScaleFactor();
    }
}
