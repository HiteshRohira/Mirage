/* Host tests for the HLS master-playlist rewrite (patch 0015). Run by run.sh
 * under ASan/UBSan. The original adjust_master_playlist returned an
 * uninitialized buffer when no URI used the sender's prefix. */
#include "airplay_video.c"

static int failures;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; fprintf(stderr, "FAIL %s:%d: ", __FILE__, __LINE__); \
    fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } } while (0)

static char *adjust(const char *in, const char *prefix, const char *local) {
    char *copy = strdup(in);
    char *out = adjust_master_playlist(copy, (int) strlen(copy), prefix, (char *) local);
    free(copy);
    return out;
}

static void test_adjust(void) {
    const char *plain = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://cdn.example/v1.m3u8\n";
    char *out = adjust(plain, "mlhls://localhost", "http://localhost:7000");
    CHECK(out && !strcmp(out, plain), "no-match case must return an exact copy, got [%s]", out ? out : "(null)");
    free(out);

    out = adjust("A mlhls://localhost/x.m3u8 B mlhls://localhost/y.m3u8", "mlhls://localhost", "http://localhost:7000");
    CHECK(out && !strcmp(out, "A http://localhost:7000/x.m3u8 B http://localhost:7000/y.m3u8"), "grow: [%s]", out);
    free(out);

    out = adjust("mlhls://localhost/x.m3u8\nmlhls://localhost/y.m3u8", "mlhls://localhost", "h:/");
    CHECK(out && !strcmp(out, "h://x.m3u8\nh://y.m3u8"), "shrink: [%s]", out);
    free(out);

    out = adjust("", "mlhls://localhost", "http://localhost:7000");
    CHECK(out && !strcmp(out, ""), "empty input");
    free(out);

    out = adjust("mlhls://localhostmlhls://localhost", "mlhls://localhost", "L");
    CHECK(out && !strcmp(out, "LL"), "adjacent: [%s]", out);
    free(out);
}

static void expect_resolve(const char *in, const char *base, const char *want) {
    char *got = resolve_relative_uris(in, base);
    CHECK(got && !strcmp(got, want), "resolve(%s)\n  want [%s]\n  got  [%s]", base, want, got ? got : "(null)");
    free(got);
}

static void test_resolve(void) {
    const char *base = "mlhls://localhost/itag/master.m3u8?sig=abc";
    expect_resolve("#EXTM3U\nv1/index.m3u8\n", base, "#EXTM3U\nmlhls://localhost/itag/v1/index.m3u8\n");
    expect_resolve("/root/index.m3u8\n", base, "mlhls://localhost/root/index.m3u8\n");
    expect_resolve("https://cdn.example/a.m3u8\n", base, "https://cdn.example/a.m3u8\n");
    expect_resolve("//cdn.example/a.m3u8\n", base, "mlhls://cdn.example/a.m3u8\n");
    expect_resolve("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"audio/en.m3u8\",NAME=\"en\"\n", base,
                   "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"mlhls://localhost/itag/audio/en.m3u8\",NAME=\"en\"\n");
    expect_resolve("#EXT-X-MEDIA:URI=\"mlhls://localhost/abs.m3u8\"\n", base, "#EXT-X-MEDIA:URI=\"mlhls://localhost/abs.m3u8\"\n");
    expect_resolve("#EXTM3U\r\nv.m3u8\r\n", base, "#EXTM3U\r\nmlhls://localhost/itag/v.m3u8\r\n");
    expect_resolve("# comment with URI=\"x\"\n", base, "# comment with URI=\"x\"\n");
    expect_resolve("v.m3u8", "mlhls://localhost", "mlhls://localhost/v.m3u8");
    expect_resolve("", base, "");
    expect_resolve("#EXT-X-MEDIA:URI=\"unterminated\n", base, "#EXT-X-MEDIA:URI=\"unterminated\n");
}

/* Safari returns ordinary relative CDN segments for Kick VOD. A cached VOD
 * does not request a refresh; the remote base must still reach the rewrite. */
static void test_media_segments(void) {
    const char *base = "https://cdn.example/vod/hls/160p30/playlist.m3u8?sig=abc";
    const char *playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n"
        "#EXT-X-KEY:METHOD=AES-128,URI=\"/keys/key.bin?token=x\"\n"
        "#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:10.000,\n0.ts\n"
        "#EXTINF:10.000,\nhttps://other.example/1.ts?sig=y\n#EXT-X-ENDLIST\n";
    airplay_video_t *av = airplay_video_init((raop_t *) 1, 7000, "en");
    char *uris[] = {strdup(base)};
    create_media_data_store(av, uris, 1);
    int count=2; float duration=20; bool endlist=true;
    CHECK(store_media_playlist(av,strdup(playlist),&count,&duration,&endlist,0)==0,"store VOD");
    for (int i=0;i<2;i++) {
        bool fetch=false; const char *remote=NULL;
        char *cached=get_media_playlist(av,&count,&duration,"/160p30/playlist.m3u8",&fetch,&remote);
        CHECK(cached && remote && !strcmp(remote,base) && !fetch,"cached VOD exposes remote base");
        if (cached && remote) {
            char *out=prepare_media_playlist(cached,remote);
            CHECK(out && strstr(out,"\nhttps://cdn.example/vod/hls/160p30/0.ts\n"),"relative segment must reach CDN");
            CHECK(out && strstr(out,"URI=\"https://cdn.example/keys/key.bin?token=x\""),"key URI");
            CHECK(out && strstr(out,"URI=\"https://cdn.example/vod/hls/160p30/init.mp4\""),"init map URI");
            CHECK(out && strstr(out,"https://other.example/1.ts?sig=y"),"absolute signed segment retained");
            free(out);
        }
        free(cached);
    }
    bool fetch=false; const char *remote=NULL;
    char *signed_match=get_media_playlist(av,&count,&duration,"/160p30/playlist.m3u8?sig=abc",&fetch,&remote);
    CHECK(signed_match && remote && !strcmp(remote,base),"signed media query retained");
    free(signed_match);
    char *wrong_query=get_media_playlist(av,&count,&duration,"/160p30/playlist.m3u8?sig=other",&fetch,&remote);
    CHECK(!wrong_query,"different signed media query must not match");
    free(wrong_query);
    airplay_video_destroy(av);
}

static int count_lines_with(const char *s, const char *needle) {
    int n = 0;
    for (const char *p = strstr(s, needle); p; p = strstr(p + 1, needle)) n++;
    return n;
}

static void test_prune(void) {
    const char *yt =
        "#EXTM3U\n"
        "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a1\",NAME=\"en\",URI=\"mlhls://localhost/a1.m3u8\"\n"
        "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a2\",NAME=\"en-hi\",URI=\"mlhls://localhost/a2.m3u8\"\n"
        "#EXT-X-MEDIA:TYPE=CLOSED-CAPTIONS,GROUP-ID=\"cc\",NAME=\"cc\",INSTREAM-ID=\"CC1\"\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=9000000,CODECS=\"vp09.00.40.08,mp4a.40.2\",RESOLUTION=1920x1080,AUDIO=\"a2\"\nmlhls://localhost/vp9.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=5000000,CODECS=\"avc1.640028,mp4a.40.2\",RESOLUTION=1920x1080,AUDIO=\"a1\"\nmlhls://localhost/1080.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=8000000,CODECS=\"avc1.640033,mp4a.40.2\",RESOLUTION=2560x1440,AUDIO=\"a1\"\nmlhls://localhost/1440.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=2500000,CODECS=\"avc1.4d401f,mp4a.40.2\",RESOLUTION=1280x720,AUDIO=\"a1\"\nmlhls://localhost/720.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=1200000,CODECS=\"avc1.4d401e,mp4a.40.2\",RESOLUTION=854x480,AUDIO=\"a1\"\nmlhls://localhost/480.m3u8\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=600000,CODECS=\"avc1.4d4015,mp4a.40.2\",RESOLUTION=640x360,AUDIO=\"a1\"\nmlhls://localhost/360.m3u8\n"
        "#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=100000,URI=\"mlhls://localhost/if.m3u8\"\n";
    int kept = -1, dropped = -1;
    char *out = prune_master_playlist(strdup(yt), 1080, &kept, &dropped);
    CHECK(kept == 3 && dropped == 3, "kept %d dropped %d", kept, dropped);
    CHECK(count_lines_with(out, "#EXT-X-STREAM-INF") == 3, "variant lines: %d", count_lines_with(out, "#EXT-X-STREAM-INF"));
    CHECK(strstr(out, "1080.m3u8") && strstr(out, "720.m3u8") && strstr(out, "360.m3u8"), "wrong picks:\n%s", out);
    CHECK(!strstr(out, "1440.m3u8") && !strstr(out, "vp9.m3u8") && !strstr(out, "480.m3u8"), "kept a dropped variant:\n%s", out);
    CHECK(strstr(out, "a1.m3u8") && !strstr(out, "a2.m3u8"), "audio rendition filter:\n%s", out);
    CHECK(strstr(out, "CLOSED-CAPTIONS") != NULL, "closed captions must stay");
    CHECK(!strstr(out, "I-FRAME"), "i-frame playlists must go");
    free(out);

    const char *vp9 = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"vp09\",RESOLUTION=3840x2160\nmlhls://localhost/v.m3u8\n";
    char *in = strdup(vp9);
    out = prune_master_playlist(in, 1080, &kept, &dropped);
    CHECK(out == in && !strcmp(out, vp9), "nothing playable: return unchanged");
    free(out);

    const char *noinfo = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=300\na.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900\nb.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=600\nc.m3u8\n";
    out = prune_master_playlist(strdup(noinfo), 1080, &kept, &dropped);
    CHECK(strstr(out, "b.m3u8") && strstr(out, "a.m3u8") && !strstr(out, "c.m3u8"), "no resolution: highest and lowest bandwidth:\n%s", out);
    free(out);
}

/* Signed links: the query is part of the address, for us and for the player. */
static void test_media_uris(void) {
    const char *master = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,URI=\"mlhls://localhost/a.m3u8?t=1,2&x=y\",NAME=\"en\"\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=1\r\nmlhls://localhost/720p/v.m3u8?token=abc\r\nmlhls://localhost/plain.m3u8";
    char **uris = NULL;
    int count = 0;
    CHECK(create_media_uri_table("mlhls://localhost", master, (int) strlen(master), &uris, &count) == 0 && count == 3,
          "media playlists found: %d", count);
    const char *want[] = { "mlhls://localhost/a.m3u8?t=1,2&x=y", "mlhls://localhost/720p/v.m3u8?token=abc", "mlhls://localhost/plain.m3u8" };
    for (int i = 0; i < count && i < 3; i++) CHECK(!strcmp(uris[i], want[i]), "uri %d: [%s]", i, uris[i]);
    for (int i = 0; i < count; i++) free(uris[i]);
    free(uris);
}

static void test_language(void) {
    airplay_video_t *av = airplay_video_init((raop_t *) 1, 7000, "fr:de");
    const char *master =
        "#EXTM3U\n"
        "#EXT-X-MEDIA:URI=\"mlhls://localhost/a1.m3u8\",TYPE=AUDIO,GROUP-ID=\"a\",DEFAULT=YES,NAME=\"En\",LANGUAGE=\"en-US\",YT-EXT-AUDIO-CONTENT-ID=\"en.1\"\n"
        "#EXT-X-MEDIA:URI=\"mlhls://localhost/a2.m3u8\",TYPE=AUDIO,GROUP-ID=\"a\",DEFAULT=NO,NAME=\"Zh\",LANGUAGE=\"zh-Hant-TW\",YT-EXT-AUDIO-CONTENT-ID=\"zh.1\"\n"
        "#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720,AUDIO=\"a\"\nmlhls://localhost/v.m3u8\n";
    /* name "En" (2) is shorter than code "en-US" (5): the old code overflowed */
    for (int round = 0; round < 3; round++) {
        char *out = select_master_playlist_language(av, strdup(master));
        CHECK(out && strstr(out, "a1.m3u8") && !strstr(out, "a2.m3u8"), "default language kept:\n%s", out ? out : "(null)");
        free(out);
    }
    CHECK(get_language_code(av) && !strcmp(get_language_code(av), "en-US"), "code: %s", get_language_code(av));
    /* malformed: second entry has no NAME */
    const char *bad =
        "#EXTM3U\n"
        "#EXT-X-MEDIA:URI=\"x\",DEFAULT=YES,NAME=\"En\",LANGUAGE=\"en\",YT-EXT-AUDIO-CONTENT-ID=\"1\"\n"
        "#EXT-X-MEDIA:URI=\"y\",DEFAULT=NO,LANGUAGE=\"de\",YT-EXT-AUDIO-CONTENT-ID=\"2\"";
    char *in = strdup(bad);
    char *out = select_master_playlist_language(av, in);
    CHECK(out == in && !strcmp(out, bad), "malformed playlist must come back unchanged");
    free(out);
    airplay_video_destroy(av);
}

/* Random and mutated playlists: no crashes, leaks or out-of-bounds access. */
static airplay_video_t *fuzz_av;
static void fuzz(void) {
    fuzz_av = airplay_video_init((raop_t *) 1, 7000, "en");
    static const char *atoms[] = { "#EXT-X-MEDIA:URI=\"u\",", "DEFAULT=YES,", "NAME=\"Ab\",", "LANGUAGE=\"zh-Hant\",",
        "YT-EXT-AUDIO-CONTENT-ID=\"1\"", "#EXTM3U", "#EXT-X-STREAM-INF:BANDWIDTH=5", "URI=\"", "\"", "mlhls://localhost",
        "/", "a.m3u8", "../", "\r", "\n", "?q=1", "#", "://", " ", "m3u8", "x" };
    srand(12345);
    for (int i = 0; i < 200000; i++) {
        char buf[512];
        size_t n = 0;
        int parts = rand() % 24;
        for (int k = 0; k < parts; k++) {
            const char *a = atoms[rand() % (sizeof(atoms) / sizeof(*atoms))];
            size_t l = strlen(a);
            if (n + l >= sizeof(buf) - 1) break;
            memcpy(buf + n, a, l);
            n += l;
        }
        if (rand() % 4 == 0 && n) buf[rand() % n] = (char) (1 + rand() % 255);
        buf[n] = '\0';
        char *r = resolve_relative_uris(buf, i % 2 ? "mlhls://localhost/d/master.m3u8" : "nonsense");
        if (r) {
            char *out = adjust(r, "mlhls://localhost", i % 3 ? "http://localhost:7000" : "L");
            CHECK(out != NULL, "adjust returned NULL");
            free(out);
            int k, d;
            r = select_master_playlist_language(fuzz_av, r);
            r = prune_master_playlist(r, 1080, &k, &d);
            char **table = NULL;
            int num = 0;
            if (create_media_uri_table("mlhls://localhost", r, (int) strlen(r), &table, &num) == 0) {
                for (int k = 0; k < num; k++) free(table[k]);
                free(table);
            }
            free(r);
        }
    }
}

int main(void) {
    CHECK(is_hls_master_request("/master.m3u8"), "master endpoint");
    CHECK(is_hls_master_request("/master.m3u8?session=abc&token=xyz"), "master query accepted");
    CHECK(!is_hls_master_request("/master.m3u8.extra"), "master suffix rejected");
    CHECK(!is_hls_master_request("/video/master.m3u8?session=abc"), "nested media not master");
    CHECK(!is_hls_master_request(NULL), "null request rejected");
    test_adjust();
    test_resolve();
    test_media_segments();
    test_prune();
    test_media_uris();
    test_language();
    fuzz();
    airplay_video_destroy(fuzz_av);
    if (failures) { fprintf(stderr, "test_hls: %d failure(s)\n", failures); return 1; }
    printf("test_hls: ok\n");
    return 0;
}
