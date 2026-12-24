package com.example.trackingdiary;

import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.mapsforge.core.graphics.GraphicFactory;
import org.mapsforge.core.graphics.TileBitmap;
import org.mapsforge.core.model.BoundingBox;
import org.mapsforge.core.model.Tag;
import org.mapsforge.core.model.Tile;
import org.mapsforge.map.awt.graphics.AwtGraphicFactory;
import org.mapsforge.map.layer.labels.MapDataStoreLabelStore;
import org.mapsforge.map.layer.renderer.DirectRenderer;
import org.mapsforge.map.layer.renderer.RendererJob;
import org.mapsforge.map.model.DisplayModel;
import org.mapsforge.map.reader.MapFile;
import org.mapsforge.map.reader.header.MapFileException;
import org.mapsforge.map.rendertheme.ExternalRenderTheme;
import org.mapsforge.map.rendertheme.XmlRenderTheme;
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleLayer;
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu;
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes;
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture;

/** PC에 저장된 Mapsforge 지도(.map)를 렌더 테마로 그린다. */
final class OfflineMap implements AutoCloseable {
    /**
     * 사용자가 고른 지도와 테마.
     *
     * @param theme 테마 파일. 내장 테마면 null
     * @param style 테마 안의 스타일 id. 테마에 스타일이 없으면 null
     */
    record Choice(Path map, Path theme, String style) {
        String name() {
            return map.getFileName().toString().replaceFirst("(?i)(\\.osm)?\\.map$", "");
        }
    }

    private static final int TILE = 256;
    private static final String LANGUAGE = "ko";

    final Choice choice;
    final double scale;
    /** 지도에 담긴 범위. 0~1 세계 좌표. */
    final Rectangle2D area;
    private final MapFile file;
    private final DisplayModel display = new DisplayModel();
    private final RenderThemeFuture theme;
    private final DirectRenderer renderer;

    /** 파일을 열고 테마를 읽는다. 테마에 그림이 많으면 몇 초 걸린다. */
    OfflineMap(Choice choice, double scale) throws IOException {
        this.choice = choice;
        this.scale = scale;
        file = open(choice.map);
        try {
            BoundingBox box = file.boundingBox();
            double left = TileKey.worldX(box.minLongitude), top = TileKey.worldY(box.maxLatitude);
            area = new Rectangle2D.Double(left, top, TileKey.worldX(box.maxLongitude) - left,
                    TileKey.worldY(box.minLatitude) - top);
            GraphicFactory graphics = AwtGraphicFactory.INSTANCE;
            display.setUserScaleFactor((float) scale);
            display.setFixedTileSize((int) Math.ceil(TILE * scale));
            XmlRenderTheme xml = choice.theme == null ? MapsforgeThemes.DEFAULT
                    : new ExternalRenderTheme(choice.theme.toFile(), menu -> categories(menu, choice.style));
            theme = new RenderThemeFuture(graphics, xml, display);
            theme.run();
            theme.get();
            // 이웃 타일의 글자까지 함께 배치해 타일 경계에서 이름이 잘리지 않게 한다.
            MapDataStoreLabelStore labels = new MapDataStoreLabelStore(file, theme, 1, display, graphics);
            renderer = new DirectRenderer(file, graphics, labels, true, null);
        } catch (ExecutionException | InterruptedException | RuntimeException | IOException e) {
            file.close();
            throw new IOException("테마를 읽지 못했습니다.", e);
        }
    }

    private static MapFile open(Path map) throws IOException {
        File file = map.toFile();
        if (!Files.isReadable(map)) throw new IOException("지도 파일을 찾을 수 없습니다: " + map);
        try {
            return new MapFile(file, LANGUAGE);
        } catch (MapFileException e) {
            throw new IOException("Mapsforge 지도 파일이 아니거나 손상되었습니다.", e);
        }
    }

    /** 지도에 들어 있는 선과 면의 태그 목록. 지도 전체를 읽지 않고 파일 머리말만 본다. */
    static List<Tag> tags(Path map) throws IOException {
        MapFile file = open(map);
        try {
            return List.of(file.getMapFileInfo().wayTags);
        } finally {
            file.close();
        }
    }

    /** 고른 스타일이 켜는 항목. null이면 모두 그린다. */
    private static Set<String> categories(XmlRenderThemeStyleMenu menu, String style) {
        XmlRenderThemeStyleLayer layer = menu.getLayer(style == null ? menu.getDefaultValue() : style);
        if (layer == null) layer = menu.getLayer(menu.getDefaultValue());
        if (layer == null) return null;
        Set<String> result = new LinkedHashSet<>(layer.getCategories());
        for (XmlRenderThemeStyleLayer overlay : layer.getOverlays()) {
            if (overlay.isEnabled()) result.addAll(overlay.getCategories());
        }
        return result;
    }

    /** 화면 타일(512픽셀) 하나를 한 단계 높은 배율의 256픽셀 타일 네 장으로 그린다. */
    BufferedImage render(TileKey key) throws IOException {
        int part = display.getTileSize();
        BufferedImage image = new BufferedImage(part * 2, part * 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            for (int i = 0; i < 4; i++) {
                int dx = i % 2, dy = i / 2;
                Tile tile = new Tile(key.x() * 2 + dx, key.y() * 2 + dy, (byte) (key.z() + 1), part);
                TileBitmap bitmap = renderer.executeJob(
                        new RendererJob(tile, file, theme, display, 1, false, false));
                if (bitmap == null) throw new IOException("지도를 그리지 못했습니다.");
                g.drawImage(AwtGraphicFactory.getBitmap(bitmap), dx * part, dy * part, null);
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    @Override
    public void close() {
        theme.decrementRefCount();
        file.close();
    }
}
