package com.riley.figuraextras.video;

import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class VideoPlayer {

    private static final int TEXT_SCALE = 24;
    private static final int GLYPH_HEIGHT = 5 * TEXT_SCALE;
    private static final int BAR_HEIGHT = GLYPH_HEIGHT + 2 * TEXT_SCALE;
    private static final int[] BAR_BG = {0, 0, 0, 255};
    private static final int[] BAR_TEXT = {35, 95, 220, 255};
    private static final String BAR_LABEL = "SUSHI TV";
    private static final int BUFFER_COUNT = 3;
    private static final Set<VideoPlayer> LIVE = ConcurrentHashMap.newKeySet();

    private static final Map<Character, String[]> FONT = new HashMap<>();
    static {
        FONT.put('S', new String[]{".##", "#..", ".#.", "..#", "##."});
        FONT.put('U', new String[]{"#.#", "#.#", "#.#", "#.#", ".#."});
        FONT.put('H', new String[]{"#.#", "#.#", "###", "#.#", "#.#"});
        FONT.put('I', new String[]{"###", ".#.", ".#.", ".#.", "###"});
        FONT.put('T', new String[]{"###", ".#.", ".#.", ".#.", ".#."});
        FONT.put('V', new String[]{"#.#", "#.#", "#.#", "#.#", ".#."});
    }

    private final String videoPath;
    private final String ffmpegPath;
    private final int width;
    private final int height;
    private final int videoHeight;
    private final int fps;
    private final int frameSize;
    private final int videoFrameSize;
    private final int barSize;
    private final ByteBuffer barBuffer;
    private final ByteBuffer[] videoBuffers;
    private final AtomicInteger latestIndex = new AtomicInteger(-1);
    private final Object processLock = new Object();
    private Process process;
    private ReadableByteChannel channel;
    private Thread decodeThread;
    private volatile boolean running;
    private boolean failed;
    private Field textureField;
    private Field pixelsField;
    private Field sizeField;
    private Method updateMethod;
    private long paintedBarFor = -1;

    public VideoPlayer(String videoPath, String ffmpegPath, int width, int height, int fps) {
        this.videoPath = videoPath;
        this.ffmpegPath = ffmpegPath;
        this.width = width;
        this.height = height;
        this.videoHeight = height - BAR_HEIGHT;
        this.fps = Math.max(1, fps);
        this.frameSize = width * height * 4;
        this.videoFrameSize = width * videoHeight * 4;
        this.barSize = width * BAR_HEIGHT * 4;
        this.barBuffer = buildBarBuffer();
        this.videoBuffers = new ByteBuffer[BUFFER_COUNT];
        for (int i = 0; i < BUFFER_COUNT; i++) {
            videoBuffers[i] = ByteBuffer.allocateDirect(videoFrameSize);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(this::close));
        LIVE.add(this);
    }

    public static void closeAll() {
        for (VideoPlayer player : LIVE) {
            player.close();
        }
    }

    public boolean paintFrame(Object figuraTexture) {
        if (failed) return false;
        try {
            if (decodeThread == null && !startDecodeThread()) {
                failed = true;
                return false;
            }
            int idx = latestIndex.get();
            if (idx < 0) return true;
            ByteBuffer dst = resolveDestination(figuraTexture);
            if (dst == null) {
                failed = true;
                return false;
            }
            dst.position(barSize);
            ByteBuffer src = videoBuffers[idx].duplicate();
            src.rewind();
            dst.put(src);
            updateMethod.invoke(figuraTexture);
            return true;
        } catch (ReflectiveOperationException e) {
            failed = true;
            System.err.println("[figuraextras] could not paint into texture: " + e);
            return false;
        }
    }

    public void close() {
        running = false;
        stopProcess();
        if (decodeThread != null) {
            decodeThread.interrupt();
            decodeThread = null;
        }
        latestIndex.set(-1);
        LIVE.remove(this);
    }

    private boolean startDecodeThread() {
        if (!start()) return false;
        running = true;
        decodeThread = new Thread(this::decodeLoop, "figuraextras-video-decoder");
        decodeThread.setDaemon(true);
        decodeThread.start();
        return true;
    }

    private void decodeLoop() {
        int nextWrite = 0;
        while (running) {
            ByteBuffer buf = videoBuffers[nextWrite];
            buf.clear();
            boolean ok;
            try {
                ok = readFullFrame(buf);
            } catch (IOException e) {
                ok = false;
            }
            if (!ok) {
                if (!running) break;
                stopProcess();
                if (!start()) {
                    failed = true;
                    break;
                }
                continue;
            }
            latestIndex.set(nextWrite);
            nextWrite = (nextWrite + 1) % BUFFER_COUNT;
        }
    }

    private boolean readFullFrame(ByteBuffer buf) throws IOException {
        ReadableByteChannel ch = channel;
        while (buf.hasRemaining()) {
            if (ch == null || ch.read(buf) < 0) return false;
        }
        return true;
    }

    private ByteBuffer resolveDestination(Object figuraTexture) throws ReflectiveOperationException {
        if (textureField == null) {
            textureField = figuraTexture.getClass().getDeclaredField("texture");
            textureField.setAccessible(true);
            updateMethod = figuraTexture.getClass().getMethod("update");
        }
        Object nativeImage = textureField.get(figuraTexture);
        if (pixelsField == null) {
            pixelsField = nativeImage.getClass().getDeclaredField("pixels");
            pixelsField.setAccessible(true);
            sizeField = nativeImage.getClass().getDeclaredField("size");
            sizeField.setAccessible(true);
        }
        long nativeSize = sizeField.getLong(nativeImage);
        if (nativeSize != frameSize) {
            System.err.println("[figuraextras] texture size mismatch: expected " + frameSize
                + " bytes but the texture's buffer is " + nativeSize + " -- refusing to write, "
                + "check the texture is RGBA and its dimensions match what VideoPlayer was given");
            return null;
        }
        long dstAddress = pixelsField.getLong(nativeImage);
        ByteBuffer dst = MemoryUtil.memByteBuffer(dstAddress, frameSize);
        if (dstAddress != paintedBarFor) {
            dst.put(barBuffer.duplicate());
            paintedBarFor = dstAddress;
        }
        return dst;
    }

    private ByteBuffer buildBarBuffer() {
        int[][][] pixels = new int[BAR_HEIGHT][width][];
        for (int y = 0; y < BAR_HEIGHT; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y][x] = BAR_BG;
            }
        }
        int textWidth = measureText(BAR_LABEL);
        int startX = Math.max(0, (width - textWidth) / 2);
        int startY = Math.max(0, (BAR_HEIGHT - GLYPH_HEIGHT) / 2);
        drawText(pixels, startX, startY, BAR_LABEL);
        ByteBuffer buf = ByteBuffer.allocateDirect(barSize);
        for (int y = 0; y < BAR_HEIGHT; y++) {
            for (int x = 0; x < width; x++) {
                int[] c = pixels[y][x];
                buf.put((byte) c[0]).put((byte) c[1]).put((byte) c[2]).put((byte) c[3]);
            }
        }
        buf.rewind();
        return buf;
    }

    private int measureText(String text) {
        int w = 0;
        for (int i = 0; i < text.length(); i++) {
            w += (text.charAt(i) == ' ' ? 2 : 4) * TEXT_SCALE;
        }
        return Math.max(0, w - TEXT_SCALE);
    }

    private void drawText(int[][][] pixels, int startX, int startY, String text) {
        int cx = startX;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ') {
                cx += 2 * TEXT_SCALE;
                continue;
            }
            String[] glyph = FONT.get(ch);
            if (glyph != null) {
                for (int r = 0; r < glyph.length; r++) {
                    String row = glyph[r];
                    for (int c = 0; c < row.length(); c++) {
                        if (row.charAt(c) != '#') continue;
                        for (int dy = 0; dy < TEXT_SCALE; dy++) {
                            for (int dx = 0; dx < TEXT_SCALE; dx++) {
                                int px = cx + c * TEXT_SCALE + dx;
                                int py = startY + r * TEXT_SCALE + dy;
                                if (px >= 0 && px < width && py >= 0 && py < BAR_HEIGHT) {
                                    pixels[py][px] = BAR_TEXT;
                                }
                            }
                        }
                    }
                }
            }
            cx += 4 * TEXT_SCALE;
        }
    }

    private boolean start() {
        List<String> command = new ArrayList<>();
        command.add(ffmpegPath);
        command.add("-re");
        command.add("-i");
        command.add(videoPath);
        command.add("-loglevel");
        command.add("error");
        command.add("-an");
        command.add("-vf");
        command.add("scale=" + width + ":" + videoHeight
            + ":force_original_aspect_ratio=decrease,pad=" + width + ":" + videoHeight + ":(ow-iw)/2:(oh-ih)/2");
        command.add("-r");
        command.add(String.valueOf(fps));
        command.add("-f");
        command.add("rawvideo");
        command.add("-pix_fmt");
        command.add("rgba");
        command.add("-");
        synchronized (processLock) {
            ProcessBuilder builder = new ProcessBuilder(command);
            try {
                process = builder.start();
            } catch (IOException e) {
                System.err.println("[figuraextras] could not start ffmpeg at " + ffmpegPath + ": " + e);
                return false;
            }
            channel = Channels.newChannel(process.getInputStream());
        }
        return true;
    }

    private void stopProcess() {
        synchronized (processLock) {
            if (process != null) {
                process.destroyForcibly();
                process = null;
            }
            channel = null;
        }
    }
}
