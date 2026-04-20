import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * TrafficController.java
 * ──────────────────────
 * The "brain" of the simulation.  Runs on a dedicated background thread and
 * drives the entire signal lifecycle:
 *
 *   IDLE → GREEN (winning lane) → YELLOW → ALL-RED → repeat
 *
 * Responsibilities:
 *   ▸ Maintains the four Lane objects (NORTH / SOUTH / EAST / WEST).
 *   ▸ Spawns a vehicle-arrival thread that adds random vehicles periodically.
 *   ▸ Calls Scheduler to choose the next green lane.
 *   ▸ Dequeues vehicles from the active green lane on each tick.
 *   ▸ Fires GUI-update callbacks via a registered listener.
 *
 * Data Structures used here:
 *   ▸ List<Lane>           – ordered lane collection
 *   ▸ HashMap<String,Lane> – O(1) lane lookup by name
 *   ▸ ScheduledExecutorService – for periodic vehicle spawning
 *   ▸ AtomicBoolean        – thread-safe running flag
 */
public class TrafficController {

    // ─── Phase Durations (seconds) ───────────────────────────────────────────

    private static final double ALL_RED_DURATION = 1.5;   // brief all-red gap

    // ─── Phases ──────────────────────────────────────────────────────────────

    public enum Phase { ALL_RED, GREEN, YELLOW }

    // ─── Lanes ───────────────────────────────────────────────────────────────

    private final List<Lane>        lanes   = new ArrayList<>();
    private final Map<String, Lane> laneMap = new HashMap<>();   // name → lane
    
    // DS UPGRADE: HashSet
    private final Set<Integer> activeVehicles = new HashSet<>();
    // DS UPGRADE: Stack
    private final Deque<String> decisionHistory = new ArrayDeque<>();

    // ─── Algorithm ───────────────────────────────────────────────────────────

    private final Scheduler scheduler = new Scheduler();

    // ─── State ───────────────────────────────────────────────────────────────

    private volatile Phase  currentPhase      = Phase.ALL_RED;
    private volatile Lane   activeLane        = null;   // lane currently GREEN
    private volatile double greenDurationSecs = Scheduler.BASE_GREEN;
    private          long   phaseStartMs      = 0;

    // ─── Threading ───────────────────────────────────────────────────────────

    private final AtomicBoolean running = new AtomicBoolean(false);

    private Thread                   controlThread;

    // ─── Routing Graph ───────────────────────────────────────────────────────
    private final RouteGraph routeGraph = new RouteGraph();
    private volatile boolean forceYellowInterrupt = false;

    // ─── Settings (adjustable from GUI) ──────────────────────────────────────

    private volatile double simulationSpeed = 1.0;   // multiplier (0.5 = slow, 2.0 = fast)

    // ─── Statistics ───────────────────────────────────────────────────────────

    private final AtomicInteger totalSignalCycles = new AtomicInteger(0);

    // ─── Listener (GUI callback) ──────────────────────────────────────────────

    public interface UpdateListener {
        void onUpdate();                              // repaint signal
        void onEmergencyAlert(String laneName);       // flash alert
        void onVehicleDequeued(Vehicle v);            // FEATURE: intersection routing animation
    }

    private UpdateListener listener;

    // ─── Constructor ──────────────────────────────────────────────────────────

    public TrafficController() {
        for (Lane.Direction d : Lane.Direction.values()) {
            Lane lane = new Lane(d);
            lanes.add(lane);
            laneMap.put(d.name(), lane);
        }
    }

    // ─── Public Control ───────────────────────────────────────────────────────

    public void setListener(UpdateListener l) { this.listener = l; }

    /** Start the simulation (spawner + control loop). */
    public synchronized void start() {
        if (running.get()) return;
        running.set(true);
        phaseStartMs = System.currentTimeMillis();

        startControlLoop();
    }

    /** Stop the simulation gracefully. */
    public synchronized void stop() {
        running.set(false);
        if (controlThread  != null) controlThread.interrupt();
        // Reset all signals to RED
        lanes.forEach(l -> l.setState(Signal.State.RED));
        activeLane = null;
        notifyListener();
    }

    /** Add a vehicle to the specified lane from the GUI. */
    public void addVehicle(String directionName, Vehicle.VehicleType type, String destName) {
        Lane lane = laneMap.get(directionName.toUpperCase());
        if (lane == null) return;
        
        RouteGraph.Node src = RouteGraph.Node.valueOf(directionName.toUpperCase());
        RouteGraph.Node dst = RouteGraph.Node.valueOf(destName.toUpperCase());
        
        Vehicle v = new Vehicle(type, src, dst);
        
        // DS UPGRADE: HashSet (prevent duplicate vehicle IDs)
        if (!activeVehicles.add(v.getId())) {
            return;
        }

        List<RouteGraph.Node> path = routeGraph.getShortestPath(src, dst);
        v.setRoutePath(path);
        
        // FINAL FIX: graph visibility
        System.out.println("-------------------------------------------------");
        System.out.println("[Dijkstra Routing] Vehicle " + v.getId() + " (" + type + ")");
        System.out.print("Computed Path: ");
        for (int i = 0; i < path.size(); i++) {
            System.out.print(path.get(i) + (i < path.size() - 1 ? " -> " : "\n"));
        }
        System.out.println("-------------------------------------------------");
        
        lane.enqueue(v);
        
        if (type == Vehicle.VehicleType.AMBULANCE) {
            if (listener != null) listener.onEmergencyAlert(directionName);
            // FEATURE: advanced emergency override
            // FINAL FIX: priority
            if (activeLane != null && activeLane != lane) {
                forceYellowInterrupt = true;
            }
        }
        notifyListener();
    }

    // ─── Control Loop ─────────────────────────────────────────────────────────

    /**
     * Main simulation loop.
     *
     * State machine:
     *   ALL_RED → select winner → GREEN (adaptive duration) → YELLOW → ALL_RED → …
     *
     * During GREEN phase: one vehicle is dequeued per tick.
     */
    private void startControlLoop() {
        controlThread = new Thread(() -> {
            while (running.get()) {
                try {
                    long tickMs = (long)(200 / simulationSpeed);   // ~5 ticks/sec at 1×

                    switch (currentPhase) {

                        case ALL_RED: {
                            // All lanes red during brief clearance gap
                            if (elapsedSecs() >= ALL_RED_DURATION / simulationSpeed) {
                                Lane winner = scheduler.selectNextGreenLane(lanes);
                                if (winner != null) {
                                    activeLane       = winner;
                                    greenDurationSecs = scheduler.computeGreenDuration(winner);
                                    
                                    // DS UPGRADE: Stack (record phase decision history)
                                    decisionHistory.push(String.format("Phase GREEN: %s | Score: %.1f | Q: %d", 
                                            winner.getName(), scheduler.getCachedScore(winner), winner.queueSize()));

                                    transitionTo(Phase.GREEN);
                                    totalSignalCycles.incrementAndGet();
                                } else {
                                    // All empty – stay in ALL_RED, reset timer so we keep checking
                                    phaseStartMs = System.currentTimeMillis();
                                }
                            }
                            break;
                        }

                        case GREEN: {
                            // Update signal states
                            lanes.forEach(l -> l.setState(
                                    l == activeLane ? Signal.State.GREEN : Signal.State.RED));

                            // Dequeue one vehicle per tick from the active lane
                            if (!activeLane.isEmpty()) {
                                Vehicle v = activeLane.dequeue();
                                if (listener != null) listener.onVehicleDequeued(v);
                                
                                // DS UPGRADE: HashSet
                                activeVehicles.remove(v.getId());
                            }

                            if (elapsedSecs() >= greenDurationSecs / simulationSpeed
                                    || activeLane.isEmpty() || forceYellowInterrupt) {
                                forceYellowInterrupt = false; // reset interrupt
                                transitionTo(Phase.YELLOW);
                            }
                            break;
                        }

                        case YELLOW: {
                            if (activeLane != null) activeLane.setState(Signal.State.YELLOW);

                            if (elapsedSecs() >= Scheduler.YELLOW_DURATION / simulationSpeed) {
                                if (activeLane != null) activeLane.setState(Signal.State.RED);
                                activeLane = null;
                                transitionTo(Phase.ALL_RED);
                            }
                            break;
                        }
                    }

                    notifyListener();
                    Thread.sleep(tickMs);

                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "TrafficControlLoop");
        controlThread.setDaemon(true);
        controlThread.start();
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private void transitionTo(Phase phase) {
        currentPhase = phase;
        phaseStartMs = System.currentTimeMillis();
    }

    private double elapsedSecs() {
        return (System.currentTimeMillis() - phaseStartMs) / 1000.0;
    }

    private void notifyListener() {
        if (listener != null) listener.onUpdate();
    }

    // ─── Getters (for GUI) ────────────────────────────────────────────────────

    public List<Lane>   getLanes()              { return Collections.unmodifiableList(lanes); }
    public Lane         getLane(String name)    { return laneMap.get(name.toUpperCase()); }
    public Lane         getActiveLane()         { return activeLane; }
    public Phase        getCurrentPhase()       { return currentPhase; }
    public boolean      isRunning()             { return running.get(); }
    public Scheduler    getScheduler()          { return scheduler; }
    public int          getTotalSignalCycles()  { return totalSignalCycles.get(); }

    public double getSimulationSpeed()          { return simulationSpeed; }
    public void   setSimulationSpeed(double s)  { this.simulationSpeed = Math.max(0.25, Math.min(4.0, s)); }
}
