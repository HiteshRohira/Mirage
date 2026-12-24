/* Host test for patches 0030 and 0032: a mirror stream that ends by itself,
 * because the sender vanished in the middle of a frame, must be cleaned up by
 * stop() so that the same connection can start mirroring again. Loopback only;
 * decryption and the clock are stubbed. */
#include "raop_rtp_mirror.c"
#include <arpa/inet.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <unistd.h>

struct mirror_buffer_s { int unused; };
static struct mirror_buffer_s stub;
mirror_buffer_t *mirror_buffer_init(logger_t *logger, const unsigned char *aeskey) { return &stub; }
void mirror_buffer_init_aes(mirror_buffer_t *b, const uint64_t *id) { }
void mirror_buffer_decrypt(mirror_buffer_t *b, unsigned char *in, unsigned char *out, int len) { memcpy(out, in, len); }
void mirror_buffer_destroy(mirror_buffer_t *b) { }
uint64_t raop_ntp_get_local_time() { return 1; }
uint64_t raop_ntp_timestamp_to_nano_seconds(uint64_t t, bool d) { return t; }
uint64_t raop_ntp_convert_remote_time(raop_ntp_t *n, uint64_t t) { return t; }
plist_err_t plist_from_bin(const char *b, uint32_t n, plist_t *p) { *p = NULL; return PLIST_ERR_FORMAT; }
plist_err_t plist_to_xml(plist_t p, char **x, uint32_t *n) { *x = NULL; *n = 0; return PLIST_ERR_FORMAT; }
void plist_free(plist_t p) { }
void raop_ntp_set_video_arrival_offset(raop_ntp_t *n, const uint64_t *o) { }

static int failures;
#define CHECK(cond, ...) do { if (!(cond)) { failures++; fprintf(stderr, "FAIL %s:%d: ", __FILE__, __LINE__); \
    fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } } while (0)

static volatile int running;
static void on_running(void *cls, bool on) { running = on; }
static volatile int frames, broken;
static void on_frame(void *cls, raop_ntp_t *n, video_decode_struct *v) { frames++; broken += v->data[0] != 0; }
static void log_cb(void *cls, int level, const char *msg) { }

static int dial(unsigned short port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK) };
    if (connect(fd, (struct sockaddr *) &a, sizeof(a))) { close(fd); return -1; }
    return fd;
}
static int open_fds(void) {
    int n = 0;
    for (int fd = 0; fd < 256; fd++) if (fcntl(fd, F_GETFD) != -1) n++;
    return n;
}

int main(void) {
    logger_t *logger = logger_init();
    logger_set_callback(logger, log_cb, NULL);
    raop_callbacks_t cbs = { 0 };
    cbs.mirror_video_running = on_running;
    cbs.video_process = on_frame;
    unsigned char key[16] = { 0 };
    raop_rtp_mirror_t *m = raop_rtp_mirror_init(logger, &cbs, NULL, "127.0.0.1", 4, key);
    CHECK(m, "init");
    int before = open_fds();
    for (int round = 0; round < 5; round++) {
        unsigned short port = 0;
        raop_rtp_mirror_start(m, &port, 0);
        CHECK(port, "round %d: mirroring did not start again", round);
        if (!port) break;
        int fd = dial(port);
        CHECK(fd >= 0, "round %d: nobody listens on the port", round);
        unsigned char packet[128 + 100] = { 1000 & 0xff, 1000 >> 8 };  /* promises 1000 bytes, sends 100 */
        if (round % 2) send(fd, packet, sizeof(packet), 0);
        usleep(60000);
        close(fd);
        for (int i = 0; round % 2 && running && i < 100; i++) usleep(10000);
        CHECK(!(round % 2) || !running, "round %d: stream did not end", round);
        usleep(60000);
        raop_rtp_mirror_stop(m);
        CHECK(!running, "round %d: still running after stop", round);
    }
    {   /* Frames of 0 to 9 bytes: too short for a length, a unit without a
         * first byte, one that is longer than the frame, a good one (patch 0035). */
        static const unsigned char body[][9] = { {0}, {0}, {0,0}, {0,0,0}, {0,0,0,0}, {0,0,0,1,0x61}, {0,0,0,9,0x61},
                                                 {0,0,0,1,0x61,0,0,0}, {0,0,0,0,0,0,0,1,0x61} };
        static const int length[] = { 0, 1, 2, 3, 4, 5, 5, 8, 9 };
        unsigned short port = 0;
        raop_rtp_mirror_start(m, &port, 0);
        int fd = dial(port);
        for (int i = 0; i < 9; i++) {
            unsigned char packet[128 + 9] = { length[i] };
            memcpy(packet + 128, body[i], length[i]);
            send(fd, packet, 128 + length[i], 0);
        }
        for (int i = 0; frames < 8 && i < 100; i++) usleep(10000);
        CHECK(frames == 8 && broken == 5, "short frames: %d arrived, %d marked", frames, broken);
        close(fd);
        raop_rtp_mirror_stop(m);
    }
    CHECK(open_fds() == before, "sockets left open: %d", open_fds() - before);
    raop_rtp_mirror_destroy(m);
    logger_destroy(logger);
    if (failures) { fprintf(stderr, "test_mirror_restart: %d failure(s)\n", failures); return 1; }
    printf("test_mirror_restart: ok\n");
    return 0;
}
