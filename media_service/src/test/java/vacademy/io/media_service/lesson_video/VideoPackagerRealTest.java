package vacademy.io.media_service.lesson_video;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the real tool: FFMPEG_PATH and FFMPEG_SAMPLE (an H.264 file) must be set. */
@EnabledIfEnvironmentVariable(named = "FFMPEG_SAMPLE", matches = ".+")
class VideoPackagerRealTest {

    @Test
    void cutsARealVideo(@TempDir Path folder) throws Exception {
        String sample = System.getenv("FFMPEG_SAMPLE");
        VideoPackager packager = new VideoPackager(System.getenv("FFMPEG_PATH"), 60);
        assertTrue(packager.canPackage(sample, folder));
        packager.cut(sample, folder, new byte[16], "00000000000000000000000000000001");
        assertTrue(Files.size(folder.resolve("s00000.ts")) > 1000);
        assertTrue(Files.readString(folder.resolve("index.m3u8")).contains("URI=\"KEYURI\""));
        assertFalse(Files.exists(folder.resolve("key.bin")));
    }
}
