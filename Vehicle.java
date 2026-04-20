import java.util.List;

/**
 * Vehicle.java
 * Represents a vehicle in the traffic simulation.
 * Encapsulates all vehicle attributes including type, arrival time, and priority.
 */
public class Vehicle {

    // ─── Enums ────────────────────────────────────────────────────────────────

    public enum VehicleType {
        CAR(1, "🚗", 28),
        BIKE(1, "🏍", 18),
        TRUCK(2, "🚛", 45),
        AMBULANCE(10, "🚑", 35);   // highest emergency priority

        private final int priority;
        private final String emoji;
        private final int length;

        VehicleType(int priority, String emoji, int length) {
            this.priority = priority;
            this.emoji = emoji;
            this.length = length;
        }

        public int getPriority() { return priority; }
        public String getEmoji()  { return emoji; }
        public int getLength() { return length; }
    }

    // ─── Fields ───────────────────────────────────────────────────────────────

    private static int idCounter = 1;          // auto-increment ID

    private final int         id;
    private final VehicleType type;
    private final long        arrivalTimeMs;    // System.currentTimeMillis() on creation
    
    // Routing details
    private final RouteGraph.Node source;
    private final RouteGraph.Node destination;
    private List<RouteGraph.Node> routePath;

    // ─── Constructor ──────────────────────────────────────────────────────────

    public Vehicle(VehicleType type, RouteGraph.Node source, RouteGraph.Node destination) {
        this.id            = idCounter++;
        this.type          = type;
        this.arrivalTimeMs = System.currentTimeMillis();
        this.source        = source;
        this.destination   = destination;
    }

    // ─── Getters ──────────────────────────────────────────────────────────────

    public int         getId()            { return id; }
    public VehicleType getType()          { return type; }
    public long        getArrivalTimeMs() { return arrivalTimeMs; }
    public RouteGraph.Node getSource()      { return source; }
    public RouteGraph.Node getDestination() { return destination; }
    public List<RouteGraph.Node> getRoutePath() { return routePath; }
    public void setRoutePath(List<RouteGraph.Node> path) { this.routePath = path; }

    /** Returns how many seconds this vehicle has been waiting. */
    public double getWaitingSeconds() {
        return (System.currentTimeMillis() - arrivalTimeMs) / 1000.0;
    }

    /** Returns true if this is an emergency vehicle. */
    public boolean isEmergency() {
        return type == VehicleType.AMBULANCE;
    }

    @Override
    public String toString() {
        return String.format("[V%d %s]", id, type.name());
    }
}
