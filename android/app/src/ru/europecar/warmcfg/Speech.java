package ru.q05cloud.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Русская озвучка. Штатный iFlytek умеет только китайский, Android-TTS на машине
 * без голосовых данных, поэтому берём синтез Google Translate (MP3 по HTTPS).
 *
 * Два пути воспроизведения:
 *  - say()   — MediaPlayer, обычный маршрут (в салон, bus0). Проверенный.
 *  - sayBus() — декодируем MP3 в PCM (MediaCodec) и играем через AudioTrack
 *    с явно выбранным устройством вывода. Так можно попасть в конкретную шину:
 *    bus0_main_media_out (салон) или bus16_outside_shout_out (наружный динамик).
 */
public final class Speech {

    /** Салон — основная медиа-шина. */
    public static final String BUS_CABIN = "bus0_main_media_out";
    /** Наружный динамик (в аудиополитике — «车外喊话» / outside shout). */
    public static final String BUS_OUTSIDE = "bus16_outside_shout_out";

    private Speech() { }

    static String url(String text) {
        String q;
        try {
            q = URLEncoder.encode(text, "UTF-8");
        } catch (Throwable t) {
            q = URLEncoder.encode(text);
        }
        return "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=ru&q=" + q;
    }

    /** Проверенный путь: MediaPlayer, штатный маршрут (салон). */
    public static String say(Context ctx, String text) {
        return say(ctx, text, 1f);
    }

    /** То же, но с громкостью 0..1 (влияет только на нашу фразу). */
    public static String say(Context ctx, String text, final float vol) {
        final CountDownLatch ready = new CountDownLatch(1);
        final StringBuilder res = new StringBuilder();
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(url(text));
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    res.append("prepared dur=").append(p.getDuration()).append(" vol=").append(vol);
                    p.setVolume(vol, vol);
                    p.start();
                    ready.countDown();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    res.append("err what=").append(what).append(" extra=").append(extra);
                    ready.countDown();
                    return true;
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer p) { p.release(); }
            });
            mp.prepareAsync();
            if (!ready.await(10, TimeUnit.SECONDS)) return "timeout";
            return res.length() == 0 ? "empty" : res.toString();
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    private static final class Pcm {
        final byte[] data;
        final int rate;
        final int channels;
        Pcm(byte[] d, int r, int c) { data = d; rate = r; channels = c; }
    }

    /** Проиграть готовый PCM в шину (для локальных клипов). */
    static String playPcm(Context ctx, byte[] data, int rate, int channels,
                          String address, float vol) throws Exception {
        return play(ctx, new Pcm(data, rate, channels), address, vol);
    }

    /** Озвучка в конкретную шину (null/пусто — обычный маршрут MediaPlayer). */
    public static String sayBus(Context ctx, String text, String address) {
        return sayBus(ctx, text, address, 1f);
    }

    public static String sayBus(Context ctx, String text, String address, float vol) {
        if (address == null || address.isEmpty()) return say(ctx, text, vol);
        long t0 = System.currentTimeMillis();
        try {
            byte[] mp3 = fetch(url(text));
            if (mp3 == null || mp3.length < 64) return "нет данных (" + (mp3 == null ? 0 : mp3.length) + " б)";
            Pcm pcm = decode(ctx, mp3);
            if (pcm == null || pcm.data.length == 0) return "не декодировалось";
            String route = play(ctx, pcm, address, vol);
            return route + " sr=" + pcm.rate + " ch=" + pcm.channels + " " + pcm.data.length + "б "
                    + (System.currentTimeMillis() - t0) + "мс";
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    private static byte[] fetch(String u) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            c.connect();
            if (c.getResponseCode() != 200) return null;
            InputStream in = Traffic.VOICE.input(c.getInputStream());
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            in.close();
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static Pcm decode(Context ctx, byte[] mp3) throws Exception {
        File f = new File(ctx.getCacheDir(), "tts.mp3");
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(mp3);
        fo.close();

        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(f.getAbsolutePath());
        int track = -1;
        String mime = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat mf = ex.getTrackFormat(i);
            String m = mf.getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith("audio/")) { track = i; mime = m; break; }
        }
        if (track < 0) { ex.release(); return null; }
        ex.selectTrack(track);

        MediaCodec codec = MediaCodec.createDecoderByType(mime);
        codec.configure(ex.getTrackFormat(track), null, null, 0);
        codec.start();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        int rate = 24000, ch = 1;
        boolean eos = false;
        while (!eos) {
            int in = codec.dequeueInputBuffer(10000);
            if (in >= 0) {
                ByteBuffer ib = codec.getInputBuffer(in);
                int sz = ex.readSampleData(ib, 0);
                if (sz < 0) {
                    codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                } else {
                    codec.queueInputBuffer(in, 0, sz, ex.getSampleTime(), 0);
                    ex.advance();
                }
            }
            int oi = codec.dequeueOutputBuffer(bi, 10000);
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat of = codec.getOutputFormat();
                rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            } else if (oi >= 0) {
                ByteBuffer ob = codec.getOutputBuffer(oi);
                if (bi.size > 0 && ob != null) {
                    ob.position(bi.offset);
                    ob.limit(bi.offset + bi.size);
                    byte[] b = new byte[bi.size];
                    ob.get(b);
                    out.write(b);
                }
                codec.releaseOutputBuffer(oi, false);
                if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eos = true;
            }
        }
        codec.stop();
        codec.release();
        ex.release();
        return new Pcm(out.toByteArray(), rate, ch);
    }

    private static String play(Context ctx, Pcm pcm, String address, float vol) throws Exception {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        int mask = pcm.channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int min = AudioTrack.getMinBufferSize(pcm.rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, Math.min(pcm.data.length, 262144));

        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(pcm.rate)
                        .setChannelMask(mask)
                        .build())
                .setBufferSizeInBytes(buf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();

        String route;
        AudioDeviceInfo dev = findDevice(am, address);
        if (dev == null) {
            route = "нет устройства " + address + " (играю по умолчанию)";
        } else {
            boolean ok = t.setPreferredDevice(dev);
            route = "dev=" + address + "(" + dev.getId() + ") set=" + ok;
        }
        t.setVolume(vol);
        route += " vol=" + vol;

        t.play();
        int off = 0;
        while (off < pcm.data.length) {
            int w = t.write(pcm.data, off, pcm.data.length - off);
            if (w <= 0) break;
            off += w;
        }
        long frames = pcm.data.length / (2L * pcm.channels);
        long until = System.currentTimeMillis() + frames * 1000L / pcm.rate + 2000;
        while (System.currentTimeMillis() < until && t.getPlaybackHeadPosition() < frames) {
            Thread.sleep(40);
        }
        route += " head=" + t.getPlaybackHeadPosition() + "/" + frames;
        t.stop();
        t.release();
        return route;
    }

    /** Устройство вывода по адресу шины (например bus16_outside_shout_out). */
    public static AudioDeviceInfo findDevice(AudioManager am, String address) {
        if (am == null || address == null) return null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (address.equals(d.getAddress())) return d;
        }
        return null;
    }

    /** Все устройства вывода — для диагностики. */
    public static String devices(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        StringBuilder sb = new StringBuilder();
        if (am == null) return "нет AudioManager";
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            sb.append(d.getId()).append(" type=").append(d.getType())
              .append(" addr='").append(d.getAddress()).append("'")
              .append(" name='").append(d.getProductName()).append("'\n");
        }
        return sb.toString().trim();
    }
}
