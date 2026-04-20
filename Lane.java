import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Deque;

/**
 * Lane.java
 * Models one directional lane at the intersection.
 *
 * Data Structures used:
 *   ▸ ArrayDeque<Vehicle>  – FIFO queue for waiting vehicles
 *   ▸ Signal               – traffic light for this lane
 *
 * Each lane tracks:
 *   - Direction name (NORTH / SOUTH / EAST / WEST)
 *   - Queue of waiting vehicles
 *   - Its own Signal object
 *   - Total vehicles that have passed through (statistics)
 *   - Cumulative waiting time (statistics)
 *   - Starvation counter (used by aging technique in Scheduler)
 */
public class Lane {

    // ─── Direction Enum ───────────────────────────────────────────────────────

    public enum Direction { NORTH, SOUTH, EAST, WEST }

    // ─── Fields ───────────────────────────────────────────────────────────────

    private final Direction      direction;
    private final Deque<Vehicle> queue;          // DS UPGRADE: Deque
    private final Signal         signal;

    // --- statistics ---
    private int    totalVehiclesPassed;
    private double totalWaitTimeSeconds;

    // --- starvation prevention ---
    private int starvationCounter;               // incremented each scheduling round when this lane is NOT chosen
    private long lastServedTimeMs;               // last time this lane had a green

    // ─── Constructor ──────────────────────────────────────────────────────────

    public Lane(Direction direction) {
        this.direction          = direction;
        this.queue              = new ArrayDeque<>();
        this.signal             = new Signal();
        this.totalVehiclesPassed = 0;
        this.totalWaitTimeSeconds = 0.0;
        this.starvationCounter  = 0;
        this.lastServedTimeMs   = System.currentTimeMillis();
    }

    // ─── Vehicle Management ───────────────────────────────────────────────────

    /** Add a new vehicle to the back of the queue. */
    public synchronized void enqueue(Vehicle v) {
        // DS UPGRADE: Deque
        queue.addLast(v);
    }

    /**
     * Dequeue ONE vehicle from the front (called each green tick).
     * Updates statistics before removing the vehicle.
     */
    public synchronized Vehicle dequeue() {
        // DS UPGRADE: Deque
        Vehicle v = queue.pollFirst();
        if (v != null) {
            totalVehiclesPassed++;
            totalWaitTimeSeconds += v.getWaitingSeconds();
        }
        return v;
    }

    /** Peek at the front vehicle without removing it. */
    public synchronized Vehicle peekFront() { return queue.peek(); }

    /** Returns true if this lane has no waiting vehicles. */
    public synchronized boolean isEmpty() { return queue.isEmpty(); }

    /** Number of vehicles currently waiting. */
    public synchronized int queueSize() { return queue.size(); }

    /**
     * Returns true if the front vehicle is an ambulance (emergency override).
     */
    public synchronized boolean hasEmergencyVehicle() {
        Vehicle front = queue.peek();
        return front != null && front.isEmergency();
    }

    /**
     * Checks entire queue — not just front — for any ambulance.
     * Used to warn the GUI even if it hasn't reached the front yet.
     */
    public synchronized boolean containsEmergency() {
        for (Vehicle v : queue) {
            if (v.isEmergency()) return true;
        }
        return false;
    }

    // ─── Scoring Support ─────────────────────────────────────────────────────

    /**
     * Maximum waiting time among all vehicles in the queue (seconds).
     * The oldest vehicle (head of queue) always has the max wait.
     */
    public synchronized double getMaxWaitingSeconds() {
        Vehicle front = queue.peek();
        return front == null ? 0 : front.getWaitingSeconds();
    }

    /** Seconds since this lane was last given a green light. */
    public double getSecondsSinceLastServed() {
        return (System.currentTimeMillis() - lastServedTimeMs) / 1000.0;
    }

    // ─── Signal Delegation ───────────────────────────────────────────────────

    public Signal         getSignal()    { return signal; }
    public Signal.State   getState()     { return signal.getState(); }
    public void           setState(Signal.State s) { signal.setState(s); }
    public boolean        isGreen()      { return signal.isGreen(); }

    // ─── Starvation Counter ───────────────────────────────────────────────────

    public int  getStarvationCounter()         { return starvationCounter; }
    public void incrementStarvation()          { starvationCounter++; }
    public void resetStarvation()              { starvationCounter = 0; lastServedTimeMs = System.currentTimeMillis(); }

    // ─── Statistics ───────────────────────────────────────────────────────────

    public int    getTotalVehiclesPassed()   { return totalVehiclesPassed; }
    public double getTotalWaitTimeSeconds()  { return totalWaitTimeSeconds; }

    /** Average waiting time per vehicle (seconds). */
    public double getAverageWaitSeconds() {
        return totalVehiclesPassed == 0 ? 0 : totalWaitTimeSeconds / totalVehiclesPassed;
    }

    // ─── Snapshot (for GUI rendering) ──────────────────────────────────────────

    /**
     * Returns a shallow copy of the vehicle queue.
     * Safe for iteration by the GUI paint thread without draining the real queue.
     */
    public synchronized List<Vehicle> getQueueSnapshot() {
        return new ArrayList<>(queue);
    }

    // ─── Identity ─────────────────────────────────────────────────────────────

    public Direction getDirection() { return direction; }
    public String    getName()      { return direction.name(); }

    @Override
    public String toString() {
        return String.format("Lane[%s | q=%d | signal=%s]", getName(), queueSize(), signal);
    }
}
