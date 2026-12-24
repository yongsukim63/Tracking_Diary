package com.example.trackingdiary;

/** 지도 타일 번호. */
record TileKey(int z, int x, int y) {
    /** 이 타일을 그리는 데 필요한 데이터 타일. */
    TileKey data(MapSource source) {
        return z <= source.maxZoom ? this : ancestor(z - source.maxZoom);
    }

    TileKey ancestor(int levels) {
        return new TileKey(z - levels, x >> levels, y >> levels);
    }

    /** 경도를 0~1 범위의 웹 메르카토르 x좌표로 바꾼다. */
    static double worldX(double lon) {
        return (lon + 180) / 360;
    }

    /** 위도를 0~1 범위의 웹 메르카토르 y좌표로 바꾼다(북쪽이 0). */
    static double worldY(double lat) {
        double sin = Math.sin(Math.toRadians(Math.max(-85.0511, Math.min(85.0511, lat))));
        return 0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI);
    }
}
