/* Host test for patch 0035: frames of any size and cut, decrypted and taken
 * apart within their own buffers. Runs under AddressSanitizer. */
#include "mirror_buffer.c"
#include <assert.h>

static void frame(mirror_buffer_t *b, const unsigned char *from, unsigned char *to, int n) {
    /* exact allocations, so that one byte too many is caught */
    unsigned char *in = malloc(n ? n : 1), *out = malloc(n ? n : 1);
    memcpy(in, from, n);
    mirror_buffer_decrypt(b, in, out, n);
    memcpy(to, out, n);
    free(in); free(out);
}

int main(void) {
    logger_t *logger = logger_init();
    unsigned char key[16] = { 1, 2, 3 }, zero[4096] = { 0 }, whole[4096], parts[4096];
    uint64_t id = 42;
    mirror_buffer_t *b = mirror_buffer_init(logger, key);
    mirror_buffer_init_aes(b, &id);
    frame(b, zero, whole, sizeof(whole));      /* the key stream itself */
    mirror_buffer_destroy(b);

    /* Every frame takes its bytes from the key stream; a frame ends its last
     * block, and the frame after it goes on inside that block. */
    unsigned seed = 7;
    for (int round = 0; round < 200; round++) {
        b = mirror_buffer_init(logger, key);
        mirror_buffer_init_aes(b, &id);
        int at = 0;
        while (at < 4000) {
            int n = rand_r(&seed) % (round % 2 ? 20 : 90);
            frame(b, zero, parts + at, n);
            at += n;
        }
        assert(!memcmp(parts, whole, at));
        mirror_buffer_destroy(b);
    }
    logger_destroy(logger);
    puts("test_mirror_frames: ok");
    return 0;
}
