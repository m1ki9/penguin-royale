package mk.penguin.game;

import java.util.concurrent.atomic.LongAdder;

final class Traffic {
    static final LongAdder IN = new LongAdder();
    static final LongAdder OUT = new LongAdder();

    private Traffic() {
    }
}
