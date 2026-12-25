package com.example.trackingdiary;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jcodec.codecs.h264.H264Encoder;
import org.jcodec.codecs.h264.encode.RateControl;
import org.jcodec.codecs.h264.io.model.SliceType;
import org.jcodec.common.Codec;
import org.jcodec.common.MuxerTrack;
import org.jcodec.common.VideoCodecMeta;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.model.ColorSpace;
import org.jcodec.common.model.Packet;
import org.jcodec.common.model.Picture;
import org.jcodec.common.model.Size;
import org.jcodec.containers.mp4.Brand;
import org.jcodec.containers.mp4.muxer.MP4Muxer;

/** H.264 영상(MP4)을 쓴다. 1초씩 나눠 여러 코어에서 압축한다. */
final class VideoFile implements AutoCloseable {
    /** 기본값(20)으로 압축하면 색이 한쪽으로 밀려 화면이 붉어진다. 14부터 눈에 띄지 않는다.
     *  앞 화면과의 차이만 적는 그림은 거칠게 해도 색이 밀리지 않아 용량을 줄인다. */
    private static final RateControl QUALITY = new RateControl() {
        @Override
        public int startPicture(Size size, int maxSize, SliceType type) {
            return type == SliceType.I ? 14 : 22;
        }

        @Override
        public int initialQpDelta() {
            return 0;
        }

        @Override
        public int accept(int bits) {
            return 0;
        }
    };

    private final int fps;
    private final SeekableByteChannel channel;
    private final MP4Muxer muxer;
    private final MuxerTrack track;
    private final int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
    private final ExecutorService workers = Executors.newFixedThreadPool(threads, r -> {
        Thread t = new Thread(r, "video-encoder");
        t.setDaemon(true);
        return t;
    });
    private final Queue<Future<List<ByteBuffer>>> waiting = new ArrayDeque<>();
    private List<Picture> group = new ArrayList<>();
    private long written;

    /** 폭과 높이는 16의 배수여야 한다. */
    VideoFile(Path file, int width, int height, int fps) throws IOException {
        this.fps = fps;
        channel = NIOUtils.writableChannel(file.toFile());
        muxer = MP4Muxer.createMP4Muxer(channel, Brand.MP4);
        track = muxer.addVideoTrack(Codec.H264,
                VideoCodecMeta.createSimpleVideoCodecMeta(new Size(width, height), ColorSpace.YUV420J));
    }

    /** @param frame TYPE_INT_RGB 그림. 돌아온 뒤에는 다시 써도 된다. */
    void add(BufferedImage frame) throws IOException {
        group.add(convert(frame));
        if (group.size() == fps) submit();
        while (waiting.size() > threads) writeNext(); // 메모리를 넘치게 쓰지 않도록 기다린다.
    }

    void finish() throws IOException {
        if (!group.isEmpty()) submit();
        while (!waiting.isEmpty()) writeNext();
        muxer.finish();
    }

    private void submit() {
        List<Picture> frames = group;
        group = new ArrayList<>();
        waiting.add(workers.submit(() -> {
            H264Encoder encoder = new H264Encoder(QUALITY); // 묶음마다 새로 시작해 따로 압축할 수 있다.
            encoder.setKeyInterval(fps);
            List<ByteBuffer> result = new ArrayList<>();
            for (Picture frame : frames) {
                ByteBuffer out = encoder.encodeFrame(frame, ByteBuffer.allocate(2 * encoder.estimateBufferSize(frame))).getData();
                byte[] bytes = new byte[out.remaining()];
                out.get(bytes);
                result.add(ByteBuffer.wrap(bytes));
            }
            return result;
        }));
    }

    private void writeNext() throws IOException {
        try {
            boolean first = true;
            for (ByteBuffer data : waiting.remove().get()) {
                track.addFrame(Packet.createPacket(data, written, fps, 1, written,
                        first ? Packet.FrameType.KEY : Packet.FrameType.INTER, null));
                first = false;
                written++;
            }
        } catch (InterruptedException e) {
            throw new InterruptedIOException();
        } catch (ExecutionException e) {
            throw new IOException("영상을 압축하지 못했습니다.", e.getCause());
        }
    }

    @Override
    public void close() throws IOException {
        workers.shutdownNow();
        channel.close();
    }

    /** 재생기가 따로 적지 않은 720p 영상에 쓰는 색 규격(BT.709, 16~235)으로 바꾼다. JCodec은 값에서 128을 뺀 부호 있는 바이트를 쓴다. */
    static Picture convert(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        int[] rgb = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        Picture picture = Picture.create(w, h, ColorSpace.YUV420J);
        byte[] luma = picture.getPlaneData(0), cb = picture.getPlaneData(1), cr = picture.getPlaneData(2);
        for (int i = 0; i < rgb.length; i++) {
            int p = rgb[i], r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
            luma[i] = (byte) ((11966 * r + 40254 * g + 4064 * b + 32768 >> 16) + 16 - 128);
        }
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int r = 0, g = 0, b = 0;
                for (int i : new int[] {y * w + x, y * w + x + 1, (y + 1) * w + x, (y + 1) * w + x + 1}) {
                    r += rgb[i] >> 16 & 255;
                    g += rgb[i] >> 8 & 255;
                    b += rgb[i] & 255;
                }
                int at = y / 2 * (w / 2) + x / 2;
                cb[at] = (byte) (-6596 * r - 22189 * g + 28784 * b + 131072 >> 18);
                cr[at] = (byte) (28784 * r - 26145 * g - 2639 * b + 131072 >> 18);
            }
        }
        return picture;
    }
}
