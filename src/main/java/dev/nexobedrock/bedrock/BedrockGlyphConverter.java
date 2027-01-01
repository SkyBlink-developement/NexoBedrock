package dev.nexobedrock.bedrock;

import dev.nexobedrock.bedrock.GlyphLayout.Glyph;
import dev.nexobedrock.bedrock.GlyphLayout.Placement;
import dev.nexobedrock.pack.JavaPack;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Converts Java bitmap font providers into Bedrock's 16x16 Unicode glyph pages. */
public final class BedrockGlyphConverter {
    public record Result(Map<String, byte[]> pages, Map<String, Integer> codepoints,
                         List<String> warnings) {
        public Result {
            pages = Map.copyOf(pages);
            codepoints = Map.copyOf(codepoints);
            warnings = List.copyOf(warnings);
        }
    }

    public Result convert(JavaPack pack) {
        return convert(pack, Map.of());
    }

    public Result convert(JavaPack pack, GuiOffsets offsets) throws IOException {
        return convert(pack, offsets.adjustments());
    }

    private Result convert(JavaPack pack, Map<String, GuiOffsets.Offset> offsets) {
        List<String> warnings = new ArrayList<>();
        GlyphLayout layout = layout(pack, offsets, warnings);
        Map<String, byte[]> output = new LinkedHashMap<>();
        if (!layout.pages().isEmpty()) {
            // Reuse one canvas. A single 4096x4096 ARGB page takes 64 MiB.
            int side = layout.pages().values().stream().mapToInt(this::cellSize).max().orElseThrow() * 16;
            var canvas = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
            for (var page : layout.pages().entrySet()) {
                output.put(String.format("font/glyph_%02X.png", page.getKey()), render(canvas, page.getValue()));
            }
            warnings.add("Glyphs Bedrock E0-F8: %d mapeamentos em %d páginas, %d posições livres. "
                    .formatted(layout.mappings().size(), output.size(), layout.freeCells())
                    + "As métricas Java de ascent/avanço não são reproduzidas exatamente.");
        }
        return new Result(output, layout.mappings(), warnings);
    }

    private GlyphLayout layout(JavaPack pack, Map<String, GuiOffsets.Offset> offsets, List<String> warnings) {
        List<Glyph> glyphs = new BitmapGlyphReader(pack, warnings).read();
        glyphs.sort(Comparator.comparing(Glyph::font).thenComparingInt(Glyph::sourceCodepoint));
        Map<String, Glyph> bySource = new LinkedHashMap<>();
        for (Glyph glyph : glyphs) {
            Glyph existing = bySource.putIfAbsent(glyph.key(), glyph);
            if (existing != null && !existing.image().equals(glyph.image())) {
                warnings.add("Codepoint U+%04X tem imagens conflitantes na fonte %s; "
                        .formatted(glyph.sourceCodepoint(), glyph.font()));
            }
        }
        return new GlyphLayout(pack, bySource.values(), offsets);
    }

    private int cellSize(List<Placement> placements) {
        return placements.stream().mapToInt(p -> Math.max(p.width(), p.height())).max().orElseThrow();
    }

    private byte[] render(BufferedImage canvas, List<Placement> placements) {
        int cellSize = cellSize(placements);
        BufferedImage page = canvas.getSubimage(0, 0, cellSize * 16, cellSize * 16);
        Graphics2D graphics = page.createGraphics();
        try {
            graphics.setComposite(AlphaComposite.Clear);
            graphics.fillRect(0, 0, page.getWidth(), page.getHeight());
            graphics.setComposite(AlphaComposite.Src);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            for (Placement p : placements) {
                int cell = p.target() & 0xFF;
                int x = (cell % 16) * cellSize + (cellSize - p.width()) / 2;
                int y = (cell / 16) * cellSize + (cellSize - p.height()) / 2;
                p.image().draw(graphics, x, y, p.width(), p.height());
            }
        } finally {
            graphics.dispose();
        }
        return png(page);
    }

    private byte[] png(BufferedImage image) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not encode Bedrock glyph page", exception);
        }
    }
}
