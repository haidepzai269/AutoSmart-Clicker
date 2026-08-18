/*
 * Copyright (C) 2026 Kevin Buzeau
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

/*
 * evdevd - touch event injection daemon.
 *
 * Runs as root (spawned through `su`), keeps the touchscreen evdev node open for
 * the whole session and executes a timed script of touch operations read from
 * stdin. Injecting through the existing node (rather than creating a new one
 * through /dev/uinput) keeps the device id, device name and axis ranges of the
 * real touchscreen, so the events are indistinguishable from the ones the
 * emulator itself produces when the user clicks.
 *
 * The event grammar below mirrors, byte for byte, what was captured from a real
 * user click on LDPlayer 9 (`getevent -lt`):
 *
 *   ABS_MT_TRACKING_ID  <id>          ABS_MT_TRACKING_ID  0xffffffff
 *   BTN_TOUCH           DOWN          BTN_TOUCH           UP
 *   ABS_MT_POSITION_X   <x>           SYN_REPORT          0
 *   ABS_MT_POSITION_Y   <y>
 *   SYN_REPORT          0
 *
 * Deliberately never emitted, because the reference stream never contains them
 * even though the driver declares support for them:
 *   - ABS_MT_SLOT       (implicit slot 0 while a single finger is down)
 *   - ABS_MT_PRESSURE   (declared with max 2, never sent)
 *   - ABS_MT_TOUCH_MAJOR
 *   - BTN_TOOL_FINGER
 * Only the axes that actually changed are sent on a move, again matching the
 * reference stream.
 *
 * Protocol (one command per line on stdin):
 *   b                        begin: resync the timeline on the current clock
 *   d <us> <slot> <x> <y>    sleep <us>, then press <slot> at <x>,<y>
 *   m <us> <slot> <x> <y>    sleep <us>, then move <slot> to <x>,<y>
 *   u <us> <slot>            sleep <us>, then release <slot>
 *   s                        flush and answer "done"
 *   q                        release everything and exit
 *
 * Answers on stdout:
 *   OK <device> <maxX> <maxY>    once, at startup
 *   ERR <reason>                 on fatal startup failure
 *   done                         after each `s`
 *
 * A contact can outlive the command that opened it, so that a lane may hold the
 * screen across several scripts. That also means every way this process can die
 * has to lift what is still down first, or the screen stays touched until the
 * device reboots: see the signal handlers and the idle watchdog below.
 */

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/ioctl.h>

#define MAX_SLOTS       16
#define EVENT_BUFFER    32
#define LINE_BUFFER     256
#define DEV_INPUT_DIR   "/dev/input"

/*
 * How long stdin may stay silent before anything still down is lifted. A held
 * contact is kept alive by a jitter stream a couple of times per second, since a
 * perfectly motionless contact is not something a hand produces, so silence for
 * this long means the writer is gone or wedged rather than deliberately still.
 */
#define WATCHDOG_TIMEOUT_MS 10000

/** Batches of queued events read before giving up on catching the id sequence up. */
#define MAX_SYNC_BATCHES 16

#define BITS_PER_LONG   (sizeof(unsigned long) * 8)
#define NBITS(x)        ((((x) - 1) / BITS_PER_LONG) + 1)
#define BIT_OFF(x)      ((x) % BITS_PER_LONG)
#define BIT_LONG(x)     ((x) / BITS_PER_LONG)
#define test_bit(bit, array) ((array[BIT_LONG(bit)] >> BIT_OFF(bit)) & 1)

/** Open file descriptor on the touchscreen evdev node. */
static int device_fd = -1;
/** Axis bounds read from the driver through EVIOCGABS. */
static int abs_max_x = 0;
static int abs_max_y = 0;

/** Tracking id currently assigned to each slot, -1 when the slot is free. */
static int slot_tracking_id[MAX_SLOTS];
/** Last coordinates written for each slot, used to skip unchanged axes. */
static int slot_last_x[MAX_SLOTS];
static int slot_last_y[MAX_SLOTS];
/** Slot the kernel is currently pointing at. Starts at 0, as the kernel does. */
static int kernel_slot = 0;
/** Number of slots currently down; drives BTN_TOUCH DOWN/UP. */
static int active_slots = 0;
/** Next tracking id to hand out. Continues the sequence already in flight. */
static int next_tracking_id = 1;

/** Batch of events accumulated until the next SYN_REPORT. */
static struct input_event event_buffer[EVENT_BUFFER];
static int event_count = 0;

/** Absolute deadline the script timeline is scheduled against. */
static struct timespec timeline;


static void timeline_reset(void) {
    clock_gettime(CLOCK_MONOTONIC, &timeline);
}

/** Sleep until the timeline reaches its current position plus delay_us. */
static void timeline_advance(long delay_us) {
    if (delay_us < 0) delay_us = 0;

    timeline.tv_nsec += (delay_us % 1000000L) * 1000L;
    timeline.tv_sec += delay_us / 1000000L;
    if (timeline.tv_nsec >= 1000000000L) {
        timeline.tv_nsec -= 1000000000L;
        timeline.tv_sec += 1;
    }

    /*
     * Absolute deadline rather than a relative sleep: a 122Hz stream would
     * otherwise accumulate the scheduling error of every single sample and end
     * up with a cadence no human hand produces.
     */
    while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &timeline, NULL) == EINTR);
}

static void queue_event(unsigned short type, unsigned short code, int value) {
    if (event_count >= EVENT_BUFFER) return;

    struct input_event *event = &event_buffer[event_count++];
    memset(event, 0, sizeof(*event));
    event->type = type;
    event->code = code;
    event->value = value;
}

/**
 * Write the whole batch in a single write() call. The reference capture shows
 * every event of a touch sharing the exact same timestamp, which is what a
 * single batched write produces; one write per event would spread them out.
 */
static void flush_events(void) {
    if (event_count == 0 || device_fd < 0) return;

    size_t size = sizeof(struct input_event) * (size_t) event_count;
    ssize_t written = write(device_fd, event_buffer, size);
    event_count = 0;

    if (written < 0) fprintf(stderr, "evdevd: write failed: %s\n", strerror(errno));
}

/*
 * Point the kernel at the requested slot. Written every time, never skipped.
 *
 * The slot pointer is device global state, and this process is not its only writer: the emulator injects its own
 * touches into the same node, and a single finger one carries no ABS_MT_SLOT at all -- it lands wherever the pointer
 * happens to be. Skipping the write when a local copy says it is already there trusts a mirror of state somebody else
 * can move, which is the same mistake the BTN_TOUCH counter used to make.
 *
 * Repeating it is free: the input core consumes ABS_MT_SLOT and never forwards it to clients, so the stream leaving
 * the device is unchanged.
 */
static void select_slot(int slot) {
    queue_event(EV_ABS, ABS_MT_SLOT, slot);
    kernel_slot = slot;
}

/*
 * Put the pointer back on slot 0 once a packet is done.
 *
 * Left on a hold slot, the next single finger touch the user makes in the emulator is written into the slot this
 * process is holding: it overwrites the held contact, and its release tears it down. From here that is invisible --
 * the slot record still says the contact is down, the keep alive still succeeds, and the hold is simply gone.
 */
static void reset_slot_pointer(void) {
    queue_event(EV_ABS, ABS_MT_SLOT, 0);
    kernel_slot = 0;
}

static int clamp(int value, int max) {
    if (value < 0) return 0;
    if (max > 0 && value > max) return max;
    return value;
}

/*
 * Catch up with the tracking ids the device is already handing out, by draining
 * the events queued for our own handle. Every evdev client owns its ring buffer,
 * so reading here consumes nothing from the rest of the system; it only tells us
 * where the sequence currently stands, and keeps our ids from running as a second
 * sequence next to the one real touches use.
 */
static void sync_tracking_id(void) {
    struct input_event pending[64];
    ssize_t bytes;

    /*
     * Bounded, because the queue is only empty on an idle device. A pointer resting
     * over the window refills it as fast as it is drained, and an unbounded drain
     * then never returns: the daemon stops answering, and the first press of a hold
     * is exactly when this runs.
     *
     * A few batches are enough for what this is for -- learning roughly where the
     * id sequence stands -- and being a little behind it costs nothing.
     */
    for (int batch = 0; batch < MAX_SYNC_BATCHES; batch++) {
        bytes = read(device_fd, pending, sizeof(pending));
        if (bytes <= 0) break;
        int count = (int) (bytes / sizeof(struct input_event));

        for (int index = 0; index < count; index++) {
            if (pending[index].type == EV_ABS &&
                pending[index].code == ABS_MT_TRACKING_ID &&
                pending[index].value >= next_tracking_id) {
                next_tracking_id = pending[index].value + 1;
            }
        }
    }
}

static void touch_down(int slot, int x, int y, int pressure) {
    if (slot < 0 || slot >= MAX_SLOTS || slot_tracking_id[slot] >= 0) return;

    if (active_slots == 0) sync_tracking_id();

    x = clamp(x, abs_max_x);
    y = clamp(y, abs_max_y);

    select_slot(slot);
    slot_tracking_id[slot] = next_tracking_id++;
    if (next_tracking_id > 0xFFFF) next_tracking_id = 1;

    queue_event(EV_ABS, ABS_MT_TRACKING_ID, slot_tracking_id[slot]);
    /*
     * Sent for every contact, not only the first one this process puts down.
     *
     * This node has more than one writer: the emulator injects its own contacts into it, from key mapping and from
     * the mouse, and those can take BTN_TOUCH back up while contacts of ours are still down. A button raised only
     * when the count kept here reaches zero is then never raised again, and every contact still down reaches
     * applications as a hover, which they ignore -- the scenario keeps injecting and nothing on screen reacts.
     *
     * Repeating it is free and invisible: the kernel input core drops a key event that does not change the state,
     * so the stream leaving the device is byte identical whenever the button was already down.
     */
    queue_event(EV_KEY, BTN_TOUCH, 1);
    /* Only where the reference stream carries one: on the first contact of a
     * multi touch gesture, never on a plain tap. */
    if (pressure >= 0) queue_event(EV_ABS, ABS_MT_PRESSURE, pressure);
    queue_event(EV_ABS, ABS_MT_POSITION_X, x);
    queue_event(EV_ABS, ABS_MT_POSITION_Y, y);
    queue_event(EV_SYN, SYN_REPORT, 0);

    slot_last_x[slot] = x;
    slot_last_y[slot] = y;
    active_slots++;

    reset_slot_pointer();
    flush_events();
}

static void touch_move(int slot, int x, int y) {
    if (slot < 0 || slot >= MAX_SLOTS || slot_tracking_id[slot] < 0) return;

    x = clamp(x, abs_max_x);
    y = clamp(y, abs_max_y);

    /*
     * No early return when the point is unchanged. The jitter draws from a couple of pixels on each axis, so it
     * repeats a point often enough to matter, and returning here would skip the BTN_TOUCH repeat below -- the very
     * thing a held contact relies on to recover the button. An extra SYN on those is cheaper than a hold that stays
     * a hover because its recovery happened to land on the same pixel twice.
     */
    select_slot(slot);
    /*
     * Same idempotent repeat as in touch_down, and the one that matters for a held contact: a contact that is only
     * ever moved after its press has no other occasion to put the button back. The keep alive jitter goes through
     * here every few hundred milliseconds, so a hold that lost BTN_TOUCH to another writer recovers on its own
     * instead of staying a hover for the rest of the run.
     */
    queue_event(EV_KEY, BTN_TOUCH, 1);
    if (x != slot_last_x[slot]) {
        queue_event(EV_ABS, ABS_MT_POSITION_X, x);
        slot_last_x[slot] = x;
    }
    if (y != slot_last_y[slot]) {
        queue_event(EV_ABS, ABS_MT_POSITION_Y, y);
        slot_last_y[slot] = y;
    }
    queue_event(EV_SYN, SYN_REPORT, 0);

    reset_slot_pointer();
    flush_events();
}

static void touch_up(int slot) {
    if (slot < 0 || slot >= MAX_SLOTS || slot_tracking_id[slot] < 0) return;

    select_slot(slot);
    queue_event(EV_ABS, ABS_MT_TRACKING_ID, -1);
    if (active_slots == 1) queue_event(EV_KEY, BTN_TOUCH, 0);
    queue_event(EV_SYN, SYN_REPORT, 0);

    slot_tracking_id[slot] = -1;
    active_slots--;

    reset_slot_pointer();
    flush_events();
}

/** Lift anything still down, so a crash or a kill never leaves a stuck finger. */
static void release_all(void) {
    for (int slot = MAX_SLOTS - 1; slot >= 0; slot--) {
        if (slot_tracking_id[slot] >= 0) touch_up(slot);
    }
}

static volatile sig_atomic_t releasing = 0;

/*
 * Every abnormal exit routes through here. SIGTERM is the common one rather than
 * the exotic one: destroying the process from the app side sends it, and without
 * a handler the default action would tear the process down with contacts still
 * down. Only write() and _exit() are used, both safe to call from a handler.
 */
static void emergency_release(int signal_number) {
    if (releasing) _exit(EXIT_FAILURE);
    releasing = 1;

    release_all();
    _exit(signal_number == SIGTERM || signal_number == SIGINT ? EXIT_SUCCESS : EXIT_FAILURE);
}

static void install_release_handlers(void) {
    static const int handled[] = { SIGTERM, SIGINT, SIGHUP, SIGQUIT, SIGSEGV, SIGBUS, SIGABRT, SIGFPE };

    for (size_t index = 0; index < sizeof(handled) / sizeof(handled[0]); index++) {
        signal(handled[index], emergency_release);
    }
}

static int is_touchscreen(int fd) {
    unsigned long abs_bits[NBITS(ABS_MAX)];
    unsigned long key_bits[NBITS(KEY_MAX)];

    memset(abs_bits, 0, sizeof(abs_bits));
    memset(key_bits, 0, sizeof(key_bits));

    if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(abs_bits)), abs_bits) < 0) return 0;
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(key_bits)), key_bits) < 0) return 0;

    return test_bit(ABS_MT_POSITION_X, abs_bits)
        && test_bit(ABS_MT_POSITION_Y, abs_bits)
        && test_bit(BTN_TOUCH, key_bits);
}

/**
 * Continue the tracking id sequence already used by the device instead of
 * restarting at 1, so injected touches do not run a second, parallel sequence
 * next to the one the emulator hands out for real clicks.
 */
static void seed_tracking_id(int fd) {
    struct input_absinfo info;

    if (ioctl(fd, EVIOCGABS(ABS_MT_TRACKING_ID), &info) == 0 && info.value > 0) {
        next_tracking_id = info.value + 1;
    }
}

/** Scan /dev/input for the touchscreen node and open it read/write. */
static int open_touchscreen(char *path_out, size_t path_size) {
    DIR *dir = opendir(DEV_INPUT_DIR);
    if (dir == NULL) return -1;

    int fd = -1;
    struct dirent *entry;

    while ((entry = readdir(dir)) != NULL) {
        if (strncmp(entry->d_name, "event", 5) != 0) continue;

        char path[LINE_BUFFER];
        snprintf(path, sizeof(path), "%s/%s", DEV_INPUT_DIR, entry->d_name);

        /* Non blocking, so draining the queued events never stalls an injection. */
        int candidate = open(path, O_RDWR | O_NONBLOCK);
        if (candidate < 0) continue;

        if (!is_touchscreen(candidate)) {
            close(candidate);
            continue;
        }

        struct input_absinfo x_info, y_info;
        if (ioctl(candidate, EVIOCGABS(ABS_MT_POSITION_X), &x_info) < 0 ||
            ioctl(candidate, EVIOCGABS(ABS_MT_POSITION_Y), &y_info) < 0) {
            close(candidate);
            continue;
        }

        abs_max_x = x_info.maximum;
        abs_max_y = y_info.maximum;
        seed_tracking_id(candidate);
        snprintf(path_out, path_size, "%s", path);
        fd = candidate;
        break;
    }

    closedir(dir);
    return fd;
}

static void handle_line(const char *line) {
    /*
     * Every command, on stderr, which the app forwards to the log. A hang here has
     * no other witness: the caller only ever sees an answer that did not come, and
     * the command that caused it is the one thing that would say where to look.
     */
    fprintf(stderr, "evdevd: < %s", line);

    long delay_us = 0;
    int slot = 0, x = 0, y = 0, pressure = -1;

    switch (line[0]) {
        case 'b':
            timeline_reset();
            break;

        case 'd':
            /* The pressure field is optional; a missing one means do not emit it. */
            if (sscanf(line + 1, "%ld %d %d %d %d", &delay_us, &slot, &x, &y, &pressure) >= 4) {
                timeline_advance(delay_us);
                touch_down(slot, x, y, pressure);
            }
            break;

        case 'm':
            if (sscanf(line + 1, "%ld %d %d %d", &delay_us, &slot, &x, &y) == 4) {
                timeline_advance(delay_us);
                touch_move(slot, x, y);
            }
            break;

        case 'u':
            if (sscanf(line + 1, "%ld %d", &delay_us, &slot) == 2) {
                timeline_advance(delay_us);
                touch_up(slot);
            }
            break;

        case 'r': {
            /*
             * Raw event passthrough, for replaying a captured stream verbatim.
             * Events accumulate until an EV_SYN closes the batch, the way the
             * higher level commands batch their own.
             */
            int type = 0, code = 0, value = 0;
            if (sscanf(line + 1, "%ld %d %d %d", &delay_us, &type, &code, &value) == 4) {
                timeline_advance(delay_us);
                queue_event((unsigned short) type, (unsigned short) code, value);
                if (type == EV_SYN) flush_events();
            }
            break;
        }

        case 's':
            printf("done\n");
            fflush(stdout);
            fprintf(stderr, "evdevd: > done\n");
            break;

        case 'q':
            release_all();
            exit(EXIT_SUCCESS);

        default:
            break;
    }
}

int main(void) {
    signal(SIGPIPE, SIG_IGN);
    install_release_handlers();

    for (int slot = 0; slot < MAX_SLOTS; slot++) slot_tracking_id[slot] = -1;

    char device_path[LINE_BUFFER];
    device_fd = open_touchscreen(device_path, sizeof(device_path));
    if (device_fd < 0) {
        printf("ERR no touchscreen node found (%s)\n", strerror(errno));
        fflush(stdout);
        return EXIT_FAILURE;
    }

    printf("OK %s %d %d\n", device_path, abs_max_x, abs_max_y);
    fflush(stdout);

    timeline_reset();

    /*
     * The watchdog below polls the descriptor, so nothing may sit in a buffer the
     * poll cannot see. A writer that sends its whole script in one write would
     * otherwise have every line after the first stuck in stdio until the pipe
     * closes, and the contacts would go down and straight back up at the end
     * rather than being held.
     */
    setvbuf(stdin, NULL, _IONBF, 0);

    struct pollfd stdin_poll;
    stdin_poll.fd = STDIN_FILENO;
    stdin_poll.events = POLLIN;

    char line[LINE_BUFFER];
    for (;;) {
        int ready = poll(&stdin_poll, 1, WATCHDOG_TIMEOUT_MS);

        if (ready < 0) {
            if (errno == EINTR) continue;
            break;
        }

        if (ready == 0) {
            /*
             * Nothing asked of us for a whole timeout. A writer that closed the
             * pipe is handled by the read below returning nothing; a writer that
             * is simply wedged never gets there, and would leave the screen held.
             */
            if (active_slots > 0) {
                fprintf(stderr, "evdevd: watchdog lifting %d contact(s) after %d ms of silence\n",
                        active_slots, WATCHDOG_TIMEOUT_MS);
                release_all();
            }
            continue;
        }

        if (fgets(line, sizeof(line), stdin) == NULL) break;
        handle_line(line);
    }

    release_all();
    close(device_fd);
    return EXIT_SUCCESS;
}
