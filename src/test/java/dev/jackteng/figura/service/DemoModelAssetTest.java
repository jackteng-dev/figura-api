package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

/** Item G: the self-made CC0 demo model passes the same validation as staff uploads and needs no external decoder. */
class DemoModelAssetTest {
    static final Path MODEL = Path.of("tools/models/figura-demo-figure.glb");

    @Test void demoModelPassesUploadValidationWithinTheDefaultLimit() throws Exception {
        byte[] bytes = Files.readAllBytes(MODEL);
        assertTrue(bytes.length < 15 * 1024 * 1024, "within the default shop.models.max-bytes");
        var counts = new GlbValidator(new ImageDecoder()).validate(bytes, 15L * 1024 * 1024);
        assertEquals(1504, counts.triangles()); assertEquals(0, counts.images());
    }
    @Test void demoModelDeclaresItsLicenseAndUsesNoExtensions() throws Exception {
        String json = new String(Files.readAllBytes(MODEL), StandardCharsets.UTF_8);
        assertTrue(json.contains("CC0-1.0"), "license in asset.copyright");
        assertFalse(json.contains("extensionsUsed"), "core glTF only: no Draco/meshopt/KTX2 decoder is ever fetched");
        assertFalse(json.contains("\"uri\""), "no external resources");
    }
}
