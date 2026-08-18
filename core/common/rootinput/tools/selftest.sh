#!/system/bin/sh
#
# Self test for the evdevd daemon, to be run on the device through `su`.
#
# Runs in independent phases so a failure is never silent:
#   0. handshake      the daemon opens the node and reports it, in the foreground
#   1. single tap     11 events, the grammar of a real user click
#   2. two contacts   26 events, the grammar of an emulator pinch
#
# getevent is line buffered only when its output is a terminal, so the caller
# must give adb a pty (`adb shell -t`). Without one, nothing shows up until
# getevent reaches its event count and exits.
#
# Usage: su -c '/data/local/tmp/selftest.sh [/dev/input/eventX]'
#

DEVICE=${1:-/dev/input/event2}
BINARY=/data/local/tmp/evdevd
SCRIPT=/data/local/tmp/evdevd-script.txt
DAEMON_LOG=/data/local/tmp/evdevd-log.txt

if [ ! -x "$BINARY" ]; then
    echo "evdevd is missing from $BINARY"
    exit 1
fi

# Run the daemon in the background on the current script, while getevent watches.
run_phase() {
    phase_label=$1
    phase_count=$2

    rm -f "$DAEMON_LOG"
    ( sleep 1; "$BINARY" < "$SCRIPT" > "$DAEMON_LOG" 2>&1 ) &

    echo ""
    echo "--- $phase_label ($phase_count events expected, Ctrl+C if it hangs) ---"
    getevent -lt -c "$phase_count" "$DEVICE"

    echo "--- daemon said ---"
    cat "$DAEMON_LOG"
}

echo "--- handshake ---"
printf 'b\nq\n' > "$SCRIPT"
"$BINARY" < "$SCRIPT"

# Press, one move while pressed, release:
#   TRACKING_ID, BTN_TOUCH, X, Y, SYN | X, Y, SYN | TRACKING_ID, BTN_TOUCH, SYN
# No ABS_MT_SLOT, slot 0 is where the kernel already is. No ABS_MT_PRESSURE,
# a real tap carries none.
printf 'b\nd 0 0 480 270 -1\nm 40000 0 483 268\nu 80000 0\ns\nq\n' > "$SCRIPT"
run_phase "single tap" 11

# Two contacts, matching the emulator pinch stream:
#   TRACKING_ID, BTN_TOUCH, PRESSURE, X, Y, SYN   first contact carries pressure
#   SLOT, TRACKING_ID, X, Y, SYN                  second contact, no BTN_TOUCH
#   SLOT, X, Y, SYN                               each contact moves on its own
#   SLOT, X, Y, SYN
#   SLOT, TRACKING_ID, SYN                        first release, no BTN_TOUCH yet
#   SLOT, TRACKING_ID, BTN_TOUCH, SYN             last release lifts BTN_TOUCH
# Raw replay of the captured pinch grammar, event by event, to tell a bug in the
# daemon logic apart from the node refusing to carry those events at all.
# Values differ from the captured ones so the input core cannot filter them out
# as unchanged. EV_SYN=0 EV_KEY=1 EV_ABS=3, BTN_TOUCH=330, ABS_MT_SLOT=47,
# ABS_MT_POSITION_X=53, ABS_MT_POSITION_Y=54, ABS_MT_TRACKING_ID=57,
# ABS_MT_PRESSURE=58. Expects 6 + 5 + 3 + 4 lines.
{
    printf 'b\n'
    printf 'r 0 3 57 300\nr 0 1 330 1\nr 0 3 58 1\nr 0 3 53 400\nr 0 3 54 300\nr 0 0 0 0\n'
    printf 'r 400 3 47 1\nr 0 3 57 301\nr 0 3 53 700\nr 0 3 54 500\nr 0 0 0 0\n'
    printf 'r 20000 3 47 0\nr 0 3 57 -1\nr 0 0 0 0\n'
    printf 'r 300 3 47 1\nr 0 3 57 -1\nr 0 1 330 0\nr 0 0 0 0\n'
    printf 's\nq\n'
} > "$SCRIPT"
run_phase "raw pinch replay" 18

# Documents the limitation of this node rather than a feature: ABS_MT_SLOT is
# consumed by the input core and never passed on, so every contact collapses onto
# slot 0 and only 14 of the 26 events of a real two contact gesture survive.
# RootInputBackend declines multi contact gestures for that reason, leaving them
# to the accessibility path. Kept last, and kept at the count it really reaches.
{
    printf 'b\n'
    printf 'd 0 0 300 200 2\nd 400 1 600 400 -1\n'
    printf 'm 15000 0 303 203\nm 10 1 597 397\n'
    printf 'u 20000 0\nu 300 1\n'
    printf 's\nq\n'
} > "$SCRIPT"
run_phase "two contacts, collapsed onto one slot" 14
