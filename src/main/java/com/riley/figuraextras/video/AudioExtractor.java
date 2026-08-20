package com.riley.figuraextras.video;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public class AudioExtractor {

    public static String extractOgg(String videoPath, String ffmpegPath) {
        List<String> command = new ArrayList<>();
        command.add(ffmpegPath);
        command.add("-i");
        command.add(videoPath);
        command.add("-vn");
        command.add("-loglevel");
        command.add("error");
        command.add("-acodec");
        command.add("libvorbis");
        command.add("-f");
        command.add("ogg");
        command.add("-");
        ProcessBuilder builder = new ProcessBuilder(command);
        try {
            Process process = builder.start();
            byte[] ogg;
            try (InputStream in = process.getInputStream()) {
                ogg = in.readAllBytes();
            }
            process.waitFor();
            if (ogg.length == 0) {
                System.err.println("[figuraextras] audio invalid");
                return null;
            }
            return Base64.getEncoder().encodeToString(ogg);
        } catch (IOException | InterruptedException e) {
            System.err.println("[figuraextras] audio extraction failed: " + e);
            return null;
        }
    }
}
