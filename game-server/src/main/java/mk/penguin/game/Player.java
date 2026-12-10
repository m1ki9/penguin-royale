package mk.penguin.game;

import mk.penguin.common.Msg;
import mk.penguin.common.Rules;

final class Player {
    final String id;
    double x, y, vx, vy;
    boolean alive = true;
    volatile Msg.Input input = new Msg.Input(false, false, false, false);

    Player(String id) {
        this.id = id;
    }

    void step() {
        vx *= Rules.FRICTION;
        vy *= Rules.FRICTION;

        double ax = (input.right() ? 1 : 0) - (input.left() ? 1 : 0);
        double ay = (input.down() ? 1 : 0) - (input.up() ? 1 : 0);
        double len = Math.hypot(ax, ay);
        if (len > 0) {
            vx += ax / len * Rules.ACCEL * Rules.DT;
            vy += ay / len * Rules.ACCEL * Rules.DT;
            double speed = Math.hypot(vx, vy);
            if (speed > Rules.MAX_SPEED) {
                vx *= Rules.MAX_SPEED / speed;
                vy *= Rules.MAX_SPEED / speed;
            }
        }

        x += vx * Rules.DT;
        y += vy * Rules.DT;
    }

    boolean isOffIce(double iceRadius) {
        return Math.hypot(x, y) > iceRadius;
    }

    Msg.PlayerState toState() {
        return new Msg.PlayerState(id, round(x), round(y), alive);
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
