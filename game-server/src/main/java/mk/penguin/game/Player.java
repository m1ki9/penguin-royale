package mk.penguin.game;

import mk.penguin.common.Msg;
import mk.penguin.common.Rules;

import java.util.ArrayDeque;

final class Player {
    final String id, name, color;
    double x, y, vx, vy;
    boolean alive = true;
    boolean bot;
    String home;
    boolean local;
    boolean connected;
    String lastHitBy;
    long lastHitTick;
    int pushes, place;
    long survivedMs;
    int charge, dashCd;
    boolean justDashed;
    volatile Msg.Input input = new Msg.Input(false, false, false, false, false, 0);
    private final ArrayDeque<Msg.Input> queued = new ArrayDeque<>();
    int ack;

    Player(String id, String name, String color, double x, double y) {
        this.id = id;
        this.name = name;
        this.color = color;
        this.x = x;
        this.y = y;
    }

    Msg.PlayerInfo toInfo() {
        return new Msg.PlayerInfo(id, name, color, bot);
    }

    synchronized void offer(Msg.Input in) {
        if (in.seq() <= ack && ack > 0)
            return;
        if (queued.size() >= Rules.MAX_QUEUED_INPUTS)
            queued.poll();
        queued.add(in);
    }

    synchronized void clearInputs() {
        queued.clear();
        input = new Msg.Input(false, false, false, false, false, 0);
    }

    void step() {
        Msg.Input next;
        synchronized (this) {
            next = queued.poll();
        }
        if (next != null) {
            input = next;
            ack = next.seq();
        }
        Msg.Input in = input;
        vx *= Rules.FRICTION;
        vy *= Rules.FRICTION;

        double ax = (in.right() ? 1 : 0) - (in.left() ? 1 : 0);
        double ay = (in.down() ? 1 : 0) - (in.up() ? 1 : 0);
        double len = Math.hypot(ax, ay);
        dash(in, ax, ay, len);
        if (len > 0) {
            double before = Math.hypot(vx, vy);
            double accel = Rules.ACCEL * (charge > 0 ? Rules.CHARGE_ACCEL_MULT : 1);
            vx += ax / len * accel * Rules.DT;
            vy += ay / len * accel * Rules.DT;
            double limit = Math.max(Rules.MAX_SPEED, before);
            double speed = Math.hypot(vx, vy);
            if (speed > limit) {
                vx *= limit / speed;
                vy *= limit / speed;
            }
        }

        x += vx * Rules.DT;
        y += vy * Rules.DT;
        if (dashCd > 0)
            dashCd--;
    }

    private void dash(Msg.Input in, double ax, double ay, double len) {
        if (in.slide() && dashCd <= 0) {
            charge = Math.min(Rules.DASH_CHARGE_TICKS, charge + 1);
            return;
        }
        if (charge == 0)
            return;
        int charged = charge;
        charge = 0;
        if (in.slide() || charged < Rules.DASH_MIN_TICKS)
            return;
        double dx = ax, dy = ay, dl = len;
        if (dl == 0) {
            dx = vx;
            dy = vy;
            dl = Math.hypot(dx, dy);
        }
        if (dl < 1e-6)
            return;
        double power = (double) charged / Rules.DASH_CHARGE_TICKS;
        double speed = Rules.DASH_MIN_SPEED + (Rules.DASH_MAX_SPEED - Rules.DASH_MIN_SPEED) * power;
        vx += dx / dl * speed;
        vy += dy / dl * speed;
        dashCd = Rules.DASH_COOLDOWN_TICKS;
        justDashed = true;
    }

    boolean isOffIce(double iceRadius) {
        return Math.hypot(x, y) > iceRadius;
    }

    Msg.PlayerState toState() {
        int chargePct = charge * 100 / Rules.DASH_CHARGE_TICKS;
        int cooldownPct = dashCd * 100 / Rules.DASH_COOLDOWN_TICKS;
        return new Msg.PlayerState(id, round(x), round(y), alive, chargePct, cooldownPct);
    }

    Msg.You toYou() {
        return new Msg.You(ack, x, y, vx, vy, charge, dashCd);
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
