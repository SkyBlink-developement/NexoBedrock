package dev.nexobedrock.bedrock;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import dev.nexobedrock.TestFixtures;
import dev.nexobedrock.conversion.BedrockPackBuilder;
import dev.nexobedrock.pack.JavaPack;
import dev.nexobedrock.pack.NexoPackReader;
import dev.nexobedrock.pack.PackSource;
import dev.nexobedrock.pack.PackSourceKind;
import dev.nexobedrock.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BedrockGlyphConverterTest {
    @Test
    void convertsBitmapProviderToSafeBedrockGlyphPageAndKeepsSourceMapping() throws Exception {
        JsonObject font = Json.parseObject("""
                {"providers":[{"type":"bitmap","file":"minecraft:gui/icon.png",
                  "height":32,"ascent":8,"chars":["\\uA410"]}]}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(),
                Map.of("minecraft:gui/icon", font),
                Map.of("minecraft:gui/icon", dev.nexobedrock.TestFixtures.png(32, 32,
                        0xFF12AB34)), java.util.Set.of(), List.of(), 0);

        BedrockGlyphConverter.Result result = new BedrockGlyphConverter().convert(pack);

        assertEquals(1, result.pages().size());
        assertNotNull(result.pages().get("font/glyph_E2.png"));
        assertEquals(0xE200, result.codepoints().get("minecraft:gui/icon:A410"));
        var image = ImageIO.read(new ByteArrayInputStream(result.pages().get("font/glyph_E2.png")));
        assertEquals(512, image.getWidth());
        assertEquals(image.getWidth(), image.getHeight());
        assertEquals(0xFF12AB34, image.getRGB(0, 0));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("ascent")));
    }

    @Test
    void allocatesDifferentBedrockPagesWhenGlyphSizesDiffer() throws Exception {
        JsonObject font = Json.parseObject("""
                {"providers":[
                  {"type":"bitmap","file":"minecraft:small.png","chars":["A"]},
                  {"type":"bitmap","file":"minecraft:large.png","chars":["B"]}
                ]}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(), Map.of("nexo:default", font),
                Map.of("minecraft:small", dev.nexobedrock.TestFixtures.png(8, 8, 0xFFFFFFFF),
                        "minecraft:large", dev.nexobedrock.TestFixtures.png(32, 32, 0xFFFFFFFF)),
                java.util.Set.of(), List.of(), 0);

        var result = new BedrockGlyphConverter().convert(pack);

        assertEquals(2, result.pages().size());
        assertEquals(0xE200, result.codepoints().get("nexo:default:0041"));
        assertEquals(0xE300, result.codepoints().get("nexo:default:0042"));
        for (byte[] bytes : result.pages().values()) {
            var page = ImageIO.read(new ByteArrayInputStream(bytes));
            assertEquals(page.getWidth(), page.getHeight());
        }
    }

    @Test
    void preservesUniquePrivateUseGlyphsAndReservesSpacePages() throws Exception {
        JsonObject font = Json.parseObject("""
                {"providers":[
                  {"type":"bitmap","file":"minecraft:small.png","chars":["\\uE201"]},
                  {"type":"space","advances":{"\\uE301":-1}},
                  {"type":"bitmap","file":"minecraft:large.png","chars":["A"]}
                ]}
                """);
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(),
                Map.of("minecraft:default", font), Map.of(
                "minecraft:small", dev.nexobedrock.TestFixtures.png(8, 8, 0xFFFFFFFF),
                "minecraft:large", dev.nexobedrock.TestFixtures.png(16, 16, 0xFFFFFFFF)),
                java.util.Set.of(), List.of(), 0);
        var result = new BedrockGlyphConverter().convert(pack);
        assertEquals(0xE201, result.codepoints().get("minecraft:default:E201"));
        assertTrue(result.codepoints().values().stream().noneMatch(cp -> (cp >> 8) == 0xE3));
        assertEquals(result.codepoints().size(),
                new java.util.HashSet<>(result.codepoints().values()).size());
        assertTrue(result.pages().containsKey("font/glyph_E2.png"));
        assertTrue(!result.pages().containsKey("font/glyph_E3.png"));
    }

    @Test
    void sharedPrivateUseCharactersAreRemappedRatherThanOverwritten() throws Exception {
        JsonObject firstFont = Json.parseObject("""
                {"providers":[{"type":"bitmap","file":"minecraft:icon.png","chars":["\\uE801"]}]}
                """);
        JsonObject secondFont = Json.parseObject("""
                {"providers":[{"type":"bitmap","file":"minecraft:other.png","chars":["\\uE801"]}]}
                """);
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(),
                Map.of("minecraft:default", firstFont, "other:default", secondFont),
                Map.of("minecraft:icon", dev.nexobedrock.TestFixtures.png(8, 8, 0xFFFFFFFF),
                        "minecraft:other", dev.nexobedrock.TestFixtures.png(8, 8, 0xFF000000)),
                java.util.Set.of(), List.of(), 0);
        var result = new BedrockGlyphConverter().convert(pack);
        assertTrue(result.pages().containsKey("font/glyph_E8.png"));
        assertTrue(!result.codepoints().get("minecraft:default:E801")
                .equals(result.codepoints().get("other:default:E801")));
    }

    @Test
    void sharesIdenticalGlyphsAcrossFontsWithoutConsumingAnotherCodepoint() throws Exception {
        JsonObject font = Json.parseObject("""
                {"providers":[{"type":"bitmap","file":"minecraft:icon.png","chars":["\\uE801"]}]}
                """);
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(),
                Map.of("minecraft:default", font, "other:default", font),
                Map.of("minecraft:icon", dev.nexobedrock.TestFixtures.png(8, 8, 0xFFFFFFFF)),
                java.util.Set.of(), List.of(), 0);

        var result = new BedrockGlyphConverter().convert(pack);

        assertEquals(0xE801, result.codepoints().get("minecraft:default:E801"));
        assertEquals(0xE801, result.codepoints().get("other:default:E801"));
        assertEquals(1, result.pages().size());
    }

    @Test
    void usesEmptyCellsWhenEveryPrivateUsePageContainsSourceGlyphs() throws Exception {
        JsonArray providers = new JsonArray();
        for (int page = 0xE2; page <= 0xF8; page++) {
            JsonObject provider = new JsonObject();
            provider.addProperty("type", "bitmap");
            provider.addProperty("file", "minecraft:icon.png");
            JsonArray chars = new JsonArray();
            chars.add(String.valueOf((char) (page << 8)));
            provider.add("chars", chars);
            providers.add(provider);
        }
        JsonObject remapped = new JsonObject();
        remapped.addProperty("type", "bitmap");
        remapped.addProperty("file", "minecraft:icon.png");
        JsonArray chars = new JsonArray();
        chars.add("A");
        remapped.add("chars", chars);
        providers.add(remapped);
        JsonObject font = new JsonObject();
        font.add("providers", providers);
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(),
                Map.of("minecraft:default", font),
                Map.of("minecraft:icon", dev.nexobedrock.TestFixtures.png(8, 8, 0xFFFFFFFF)),
                java.util.Set.of(), List.of(), 0);

        var result = new BedrockGlyphConverter().convert(pack);

        assertEquals(0xE201, result.codepoints().get("minecraft:default:0041"));
        assertEquals(23, result.pages().size());
        assertTrue(result.pages().containsKey("font/glyph_E2.png"));
    }

    @Test
    void usesOtherPrivateUsePagesWhenE2ToF8AreReserved() throws Exception {
        JsonObject advances = new JsonObject();
        for (int page = 0xE2; page <= 0xF8; page++) {
            for (int cell = 0; cell < 256; cell++) {
                advances.addProperty(String.valueOf((char) ((page << 8) | cell)), 1);
            }
        }
        JsonObject space = new JsonObject();
        space.addProperty("type", "space");
        space.add("advances", advances);
        JsonObject bitmap = new JsonObject();
        bitmap.addProperty("type", "bitmap");
        bitmap.addProperty("file", "minecraft:icon.png");
        JsonArray chars = new JsonArray();
        chars.add("A");
        bitmap.add("chars", chars);
        JsonArray providers = new JsonArray();
        providers.add(space);
        providers.add(bitmap);
        JsonObject font = new JsonObject();
        font.add("providers", providers);
        JavaPack pack = new JavaPack("test", "hash", Map.of(), Map.of(),
                Map.of("minecraft:default", font),
                Map.of("minecraft:icon", dev.nexobedrock.TestFixtures.png(8, 8, 0xFFFFFFFF)),
                java.util.Set.of(), List.of(), 0);

        var result = new BedrockGlyphConverter().convert(pack);

        assertEquals(0xE000, result.codepoints().get("minecraft:default:0041"));
        assertTrue(result.pages().containsKey("font/glyph_E0.png"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "NEXOBEDROCK_REAL_GLYPHS", matches = "true")
    void convertsGeneratedSkyBlinkFonts(@TempDir Path temp) throws Exception {
        Path zip = Path.of(System.getenv("NEXOBEDROCK_REAL_PACK"));
        JavaPack pack = new NexoPackReader().read(
                new PackSource(PackSourceKind.ZIP, zip), 512);

        var result = new BedrockPackBuilder().build(pack, List.of(), TestFixtures.config(),
                pack.sourceHash(), "test", temp);
        GlyphPackAssertions.verify(pack, result.mcpackPath());
    }
}
