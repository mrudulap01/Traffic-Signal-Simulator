/**
 * Signal.java
 * Represents the state machine for a traffic signal.
 * Manages RED → GREEN → YELLOW → RED cycling.
 */
public class Signal {

    // ─── Enum ─────────────────────────────────────────────────────────────────

    public enum State {
        RED, GREEN, YELLOW
    }

    // ─── Fields ───────────────────────────────────────────────────────────────

    private State state;
    private long  stateChangedAtMs;   // when did the current state begin?

    // ─── Constructor ──────────────────────────────────────────────────────────

    public Signal() {
        this.state            = State.RED;
        this.stateChangedAtMs = System.currentTimeMillis();
    }

    // ─── State Control ────────────────────────────────────────────────────────

    public void setState(State newState) {
        this.state            = newState;
        this.stateChangedAtMs = System.currentTimeMillis();
    }

    public State getState() { return state; }

    /** Seconds the signal has been in its current state. */
    public double getTimeInCurrentState() {
        return (System.currentTimeMillis() - stateChangedAtMs) / 1000.0;
    }

    // ─── Convenience Checks ───────────────────────────────────────────────────

    public boolean isGreen()  { return state == State.GREEN;  }
    public boolean isRed()    { return state == State.RED;    }
    public boolean isYellow() { return state == State.YELLOW; }

    // ─── Color Representation (for GUI painting) ──────────────────────────────

    public java.awt.Color getColor() {
        switch (state) {
            case GREEN:  return new java.awt.Color(0x00E676);   // vivid green
            case YELLOW: return new java.awt.Color(0xFFD600);   // vivid yellow
            default:     return new java.awt.Color(0xF44336);   // vivid red
        }
    }

    @Override
    public String toString() { return state.name(); }
}
