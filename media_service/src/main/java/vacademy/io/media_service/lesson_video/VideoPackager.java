package vacademy.io.media_service.lesson_video;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cuts a video into locked pieces with ffmpeg. The picture and sound are copied as they are
 * ({@code -c copy}), so there is no quality loss and almost no processor time.
 */
@Component
public class VideoPackager {

    /** Long pieces keep the number of CDN requests low: about 180 an hour watched. */
    static final int PIECE_SECONDS = 20;

    private static final Pattern VIDEO = Pattern.compile("Stream #\\S+.*?: Video: (\\w+)");
    private static final Pattern AUDIO = Pattern.compile("Stream #\\S+.*?: Audio: (\\w+)");

    private final String ffmpeg;
    private final long timeoutSeconds;

    public VideoPackager(@Value("${lesson-video.ffmpeg-path:ffmpeg}") String ffmpeg,
                         @Value("${lesson-video.timeout-seconds:1800}") long timeoutSeconds) {
        this.ffmpeg = ffmpeg;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** Every browser and phone plays H.264 with AAC or MP3 sound from pieces; other formats do not qualify. */
    public boolean canPackage(String input, Path folder) throws IOException {
        Path out = folder.resolve("probe.txt");
        run(List.of(ffmpeg, "-hide_banner", "-i", input), out, 120); // exits non-zero by design: no output given
        return playable(Files.readString(out));
    }

    static boolean playable(String probe) {
        Matcher video = VIDEO.matcher(probe);
        if (!video.find() || !"h264".equals(video.group(1))) {
            return false;
        }
        Matcher audio = AUDIO.matcher(probe);
        return !audio.find() || List.of("aac", "mp3").contains(audio.group(1));
    }

    /** Writes {@code index.m3u8} and the pieces into {@code folder}. */
    public void cut(String input, Path folder, byte[] key, String ivHex) throws IOException {
        Path keyFile = folder.resolve("key.bin");
        Path keyInfo = folder.resolve("key.info");
        Path errors = folder.resolve("errors.txt");
        try {
            Files.write(keyFile, key);
            Files.writeString(keyInfo, "KEYURI\n" + keyFile.toAbsolutePath() + "\n" + ivHex + "\n");
            int exit = run(List.of("nice", "-n", "19", ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-i", input, "-map", "0:v:0", "-map", "0:a:0?", "-c", "copy",
                    "-f", "hls", "-hls_time", String.valueOf(PIECE_SECONDS), "-hls_playlist_type", "vod",
                    "-hls_key_info_file", keyInfo.toString(),
                    "-hls_segment_filename", folder.resolve("s%05d.ts").toString(),
                    folder.resolve("index.m3u8").toString()), errors, timeoutSeconds);
            if (exit != 0) {
                throw new IOException("ffmpeg exit " + exit);
            }
        } finally {
            Files.deleteIfExists(keyFile);
            Files.deleteIfExists(keyInfo);
        }
    }

    private int run(List<String> command, Path output, long seconds) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(output.toFile()).start();
        try {
            process.getOutputStream().close();
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
                throw new IOException("ffmpeg took longer than " + seconds + " s");
            }
            return process.exitValue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } finally {
            process.destroyForcibly();
        }
    }
}
