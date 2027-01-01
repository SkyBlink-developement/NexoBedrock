package dev.nexobedrock.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.nexobedrock.bedrock.GlyphLayout.Glyph;
import dev.nexobedrock.pack.JavaPack;
import dev.nexobedrock.util.Names;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.nexobedrock.bedrock.GlyphLayout.isPrivateUse;

/** Reads bitmap cells once per conversion. Cache only selected cells, never the whole sprite sheet. */
final class BitmapGlyphReader {
    private final JavaPack pack;
    private final List<String> warnings;
    private final List<Glyph> glyphs = new ArrayList<>();
    private final Map<GlyphBitmap, GlyphBitmap> images = new HashMap<>();
    private final Map<String, GlyphBitmap> standalone = new HashMap<>();
    private int skipped;

    BitmapGlyphReader(JavaPack pack, List<String> warnings) {
        this.pack = pack;
        this.warnings = warnings;
    }

    List<Glyph> read() {
        for (var font : pack.fonts().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            JsonArray providers = font.getValue().getAsJsonArray("providers");
            if (providers == null) {
                warnings.add("Fonte sem array providers: " + font.getKey());
                continue;
            }
            for (int index = 0; index < providers.size(); index++) {
                JsonElement element = providers.get(index);
                if (!element.isJsonObject()) continue;
                JsonObject provider = element.getAsJsonObject();
                String type = string(provider, "type");
                if ("bitmap".equals(type)) {
                    readBitmap(font.getKey(), index, provider);
                } else if ("space".equals(type) || "reference".equals(type)) {
                    warnings.add("Provider %s[%d] (%s) não é bitmap; conversão visual ignorada"
                            .formatted(font.getKey(), index, type));
                }
            }
        }
        if (skipped > 0) {
            warnings.add("Ignorados %d caracteres bitmap fora da área privada de Unicode ".formatted(skipped)
                    + "em fontes de HUD e plugins; fontes Nexo e Minecraft foram preservadas.");
        }
        return glyphs;
    }

    private void readBitmap(String font, int index, JsonObject provider) {
        String raw = string(provider, "file");
        JsonArray chars = provider.getAsJsonArray("chars");
        String id = font + "[" + index + "]";
        if (raw == null || chars == null || chars.isEmpty()) {
            warnings.add("Bitmap provider incompleto: " + id);
            return;
        }
        int[][] rows = selectedCells(font, id, chars);
        if (rows == null) return;
        String texture = Names.normalizeKey(raw, "minecraft");
        if (texture == null) {
            warnings.add("Caminho de bitmap inválido: " + raw);
            return;
        }
        String path = Names.pathOf(texture);
        if (path.startsWith("textures/")) {
            texture = Names.namespaceOf(texture) + ":" + path.substring("textures/".length());
        }
        int height = ChestGuiOverlayWriter.overlayHeight(provider);
        boolean single = rows.length == 1 && rows[0].length == 1;
        if (single && standalone.containsKey(texture)) {
            glyphs.add(new Glyph(font, rows[0][0], standalone.get(texture), height));
            return;
        }
        BufferedImage sheet = decode(font, texture);
        if (sheet == null) return;
        if (sheet.getWidth() % rows[0].length != 0 || sheet.getHeight() % rows.length != 0) {
            warnings.add("Grade bitmap incompatível com chars: " + id);
            return;
        }
        int w = sheet.getWidth() / rows[0].length;
        int h = sheet.getHeight() / rows.length;
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length; x++) {
                if (rows[y][x] == 0) continue;
                var cell = new GlyphBitmap(sheet.getSubimage(x * w, y * h, w, h));
                GlyphBitmap image = images.computeIfAbsent(cell, key -> key);
                if (single) standalone.put(texture, image);
                glyphs.add(new Glyph(font, rows[y][x], image, height));
            }
        }
    }

    private int[][] selectedCells(String font, String id, JsonArray chars) {
        boolean all = font.startsWith("nexo:") || font.startsWith("minecraft:");
        boolean found = false;
        int[][] rows = new int[chars.size()][];
        for (int y = 0; y < rows.length; y++) {
            var row = chars.get(y);
            if (!row.isJsonPrimitive() || !row.getAsJsonPrimitive().isString()) {
                warnings.add("Linha chars inválida: " + id);
                return null;
            }
            rows[y] = row.getAsString().codePoints().toArray();
            if (rows[y].length == 0 || rows[y].length != rows[0].length) {
                warnings.add("Grade bitmap incompatível com chars: " + id);
                return null;
            }
            for (int x = 0; x < rows[y].length; x++) {
                int cp = rows[y][x];
                if (cp == 0) continue;
                if (all || isPrivateUse(cp)) {
                    found = true;
                } else {
                    rows[y][x] = 0;
                    skipped++;
                }
            }
        }
        return found ? rows : null;
    }

    private BufferedImage decode(String font, String texture) {
        byte[] bytes = pack.texture(texture);
        if (bytes == null) {
            warnings.add("Textura de fonte ausente: " + texture + " (" + font + ")");
            return null;
        }
        try {
            BufferedImage sheet = ImageIO.read(new ByteArrayInputStream(bytes));
            if (sheet == null) warnings.add("PNG de fonte inválido: " + texture);
            return sheet;
        } catch (IOException exception) {
            warnings.add("PNG de fonte inválido: " + texture);
            return null;
        }
    }

    private String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive()
                && element.getAsJsonPrimitive().isString() ? element.getAsString() : null;
    }
}
