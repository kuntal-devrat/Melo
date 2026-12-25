package app.morphe.extension.instagram.patches.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import app.morphe.extension.crimera.PikoUtils;
import app.morphe.extension.instagram.constants.Constants;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {35}, manifest = Config.NONE)
public class DownloadMappingTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void mappingsPathUsesMeloRawDevDirectory() {
        assertEquals(
                "https://raw.githubusercontent.com/kuntal-devrat/Melo/dev/docs/mappings/",
                Constants.PIKO_MAPPINGS_PATH
        );
    }

    @Test
    public void writeFileCreatesMissingParentDirectory() throws Exception {
        File nested = new File(temp.getRoot(), "mobileconfig/id_name_mapping.json");
        assertTrue(PikoUtils.writeFile(nested, "{}".getBytes(StandardCharsets.UTF_8), false));
        assertTrue(nested.isFile());
        assertEquals("{}", new String(Files.readAllBytes(nested.toPath()), StandardCharsets.UTF_8));
    }
}
