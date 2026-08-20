package com.riley.figuraextras.video;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VideoLoader implements AutoCloseable {

    private static final Pattern PROGRESS = Pattern.compile("\\[download\\].*?(\\d+(?:\\.\\d+)?)%");

    public enum Status {
        READY,
        DOWNLOADING,
        FAILED,
        CLOSED
    }

    private final String source;
    private final String ytDlpPath;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Status status;
    private volatile double progress;
    private volatile Path videoPath;
    private volatile String error;
    private volatile Process process;
    private volatile Path downloadDirectory;

    public VideoLoader(String source) {
        this(source, null);
    }

    public VideoLoader(String source, String ytDlpPath) {
        this.source = Objects.requireNonNull(source, "source").trim();
        if (this.source.isEmpty()) throw new IllegalArgumentException("source cannot be empty");
        this.ytDlpPath = ytDlpPath == null || ytDlpPath.isBlank() ? "yt-dlp" : ytDlpPath;
        if (isRemoteSource()) {
            status = Status.DOWNLOADING;
            progress = -1.0;
            startDownload();
        } else {
            Path localPath;
            try {
                localPath = Path.of(this.source);
            } catch (RuntimeException e) {
                localPath = null;
            }
            if (localPath != null && Files.isRegularFile(localPath)) {
                videoPath = localPath.toAbsolutePath().normalize();
                status = Status.READY;
                progress = 1.0;
            } else {
                status = Status.FAILED;
                error = "source is not a local file or an HTTP(S) URL";
            }
        }
    }

    public Status getStatus() {
        return status;
    }

    public boolean isReady() {
        return status == Status.READY;
    }

    public boolean isDownloading() {
        return status == Status.DOWNLOADING;
    }

    public boolean hasFailed() {
        return status == Status.FAILED;
    }

    public double getDownloadProgress() {
        return progress;
    }

    public String getVideoPath() {
        Path path = videoPath;
        return path == null ? null : path.toString();
    }

    public String getError() {
        return error;
    }

    public VideoPlayer createVideoPlayer(String ffmpegPath, int width, int height, int fps) {
        if (!isReady()) {
            throw new IllegalStateException("video is not ready; current status is " + status);
        }
        return new VideoPlayer(getVideoPath(), ffmpegPath, width, height, fps);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        Process activeProcess = process;
        if (activeProcess != null) activeProcess.destroyForcibly();
        status = Status.CLOSED;
        Path directory = downloadDirectory;
        if (directory != null) {
            try {
                Files.walk(directory)
                    .sorted(Comparator.reverseOrder())
                    .forEach(VideoLoader::deleteQuietly);
            } catch (IOException ignored) {
            }
        }
    }

    private void startDownload() {
        if (!isRemoteSource()) {
            status = Status.FAILED;
            error = "source is not a local file or an HTTP(S) URL";
            return;
        }
        Thread downloadThread = new Thread(this::download, "figuraextras-video-download");
        downloadThread.setDaemon(true);
        downloadThread.start();
    }

    private void download() {
        try {
            downloadDirectory = Files.createTempDirectory("figuraextras-video-");
            Path template = downloadDirectory.resolve("video.%(ext)s");
            ProcessBuilder builder = new ProcessBuilder(
                ytDlpPath, "--newline", "--progress", "--no-playlist", "--no-part",
                "-o", template.toString(), source
            );
            builder.redirectErrorStream(true);
            process = builder.start();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!closed.get() && (line = reader.readLine()) != null) {
                    updateProgress(line);
                }
            }
            int exitCode = process.waitFor();
            if (closed.get()) return;
            if (exitCode != 0) {
                fail("yt-dlp exited with code " + exitCode);
                return;
            }
            Path downloaded = findDownloadedFile();
            if (downloaded == null) {
                fail("yt-dlp completed without producing a video file");
                return;
            }
            videoPath = downloaded;
            progress = 1.0;
            status = Status.READY;
        } catch (IOException e) {
            if (!closed.get()) fail("could not run yt-dlp: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (!closed.get()) fail("video download was interrupted");
        } finally {
            process = null;
        }
    }

    private void updateProgress(String line) {
        Matcher matcher = PROGRESS.matcher(line);
        if (matcher.find()) {
            progress = Math.max(0.0, Math.min(1.0, Double.parseDouble(matcher.group(1)) / 100.0));
        }
    }

    private Path findDownloadedFile() throws IOException {
        try (var files = Files.list(downloadDirectory)) {
            return files.filter(Files::isRegularFile)
                .filter(path -> !path.getFileName().toString().endsWith(".part"))
                .findFirst()
                .orElse(null);
        }
    }

    private boolean isRemoteSource() {
        try {
            String scheme = URI.create(source).getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void fail(String message) {
        error = message;
        status = Status.FAILED;
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }
}