import java.util.List;
import java.util.PriorityQueue;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

/**
 * Scheduler.java
 * ──────────────
 * Core algorithm module implementing:
 *
 *  1. SCORING FORMULA
 *       score = (vehicleCount × W_COUNT)
 *             + (maxWaitSecs   × W_WAIT)
 *             + (emergencyBonus if ambulance is present)
 *             + (agingBonus    × starvationCounter)
 *
 *  2. MAX-HEAP PRIORITY QUEUE
 *       All lanes are ranked by score; the highest-score lane receives GREEN.
 *
 *  3. STARVATION PREVENTION (Aging)
 *       Each round that a non-empty lane is NOT chosen, its starvation counter
 *       increases by 1.  The aging bonus grows linearly so that every lane
 *       eventually gets served, preventing indefinite starvation.
 *
 *  4. EMERGENCY OVERRIDE
 *       A lane containing an ambulance receives a large one-shot bonus that
 *       almost always guarantees it the very next green phase.
 *
 *  5. ADAPTIVE GREEN DURATION
 *       The duration of the green phase scales with congestion:
 *         greenDuration = BASE_GREEN + (queueSize × SECONDS_PER_VEHICLE)
 *       capped at MAX_GREEN seconds.
 *
 * Data Structures:
 *   ▸ PriorityQueue<LaneEntry>  – max-heap (score-based ranking)
 *   ▸ HashMap<Lane, Double>     – caches computed scores for GUI display
 */
public class Scheduler {

    // ─── Weight Constants (tune these for different traffic behaviours) ────────

    private static final double W_COUNT     = 3.0;   // weight per waiting vehicle
    private static final double W_WAIT      = 1.5;   // weight per second of max wait
    private static final double W_AGING     = 2.0;   // bonus per starvation tick
    private static final double W_EMERGENCY = 500.0; // massive bonus for ambulance lanes

    // ─── Adaptive Timing Constants ────────────────────────────────────────────

    public  static final double BASE_GREEN             = 5.0;   // seconds
    private static final double SECONDS_PER_VEHICLE    = 1.2;   // extra green per vehicle
    public  static final double MAX_GREEN              = 25.0;  // cap
    public  static final double YELLOW_DURATION        = 2.0;   // fixed yellow phase
    public  static final double STARVATION_THRESHOLD   = 5;     // rounds before aging kicks in

    // ─── Score Cache for GUI ─────────────────────────────────────────────────

    private final Map<Lane, Double> scoreCache = new HashMap<>();

    // DS UPGRADE: Circular Queue
    private final Lane.Direction[] circularOrder = {
        Lane.Direction.NORTH, Lane.Direction.EAST, Lane.Direction.SOUTH, Lane.Direction.WEST
    };
    private int circularIndex = 0;

    private int getCircularDistance(Lane.Direction target) {
        int targetIdx = 0;
        for (int i = 0; i < 4; i++) {
            if (circularOrder[i] == target) targetIdx = i;
        }
        return (targetIdx - circularIndex + 4) % 4;
    }

    // DS UPGRADE: Heap scoring with Lane Priority
    private double getLanePriorityWeight(Lane lane) {
        if (lane.getDirection() == Lane.Direction.NORTH || lane.getDirection() == Lane.Direction.SOUTH) {
            return 10.0;
        }
        return 0.0;
    }

    // ─── Inner Helper ─────────────────────────────────────────────────────────

    /** Wrapper to store (lane, score) pairs in the priority queue. */
    private static class LaneEntry {
        final Lane   lane;
        final double score;
        LaneEntry(Lane lane, double score) { this.lane = lane; this.score = score; }
    }

    // ─── Public API ───────────────────────────────────────────────────────────

    /**
     * Selects the lane that should receive the next GREEN signal.
     *
     * Algorithm:
     *  1. Compute score for every lane.
     *  2. Insert into a max-heap (PriorityQueue with reversed comparator).
     *  3. Poll the best lane.
     *  4. Increment starvation counters for all OTHER non-empty lanes.
     *  5. Reset starvation counter for the chosen lane.
     *
     * @param lanes – ordered list of all four Lane objects
     * @return the Lane that should go GREEN next, or null if all queues are empty
     */
    public Lane selectNextGreenLane(List<Lane> lanes) {

        // 1. Build max-heap ordered by score (descending)
        // DS UPGRADE: Circular Queue tie-breaker
        PriorityQueue<LaneEntry> maxHeap = new PriorityQueue<>((e1, e2) -> {
            int cmp = Double.compare(e2.score, e1.score);
            if (cmp != 0) return cmp;
            return Integer.compare(
                getCircularDistance(e1.lane.getDirection()),
                getCircularDistance(e2.lane.getDirection())
            );
        });

        for (Lane lane : lanes) {
            double score = computeScore(lane);
            scoreCache.put(lane, score);
            if (lane.queueSize() > 0) {
                maxHeap.offer(new LaneEntry(lane, score));
            }
        }

        if (maxHeap.isEmpty()) return null; // all queues empty

        // 2. Winning lane
        LaneEntry winner = maxHeap.poll();

        // 3. Aging – increment starvation for non-winners that have vehicles
        for (Lane lane : lanes) {
            if (lane != winner.lane && !lane.isEmpty()) {
                lane.incrementStarvation();
            }
        }

        // 4. Reset winner's starvation
        winner.lane.resetStarvation();
        
        // DS UPGRADE: Circular Queue (Advance pointer)
        for (int i = 0; i < 4; i++) {
            if (circularOrder[i] == winner.lane.getDirection()) {
                circularIndex = i;
                break;
            }
        }

        return winner.lane;
    }

    /**
     * Computes the scheduling score for a given lane.
     *
     * score = (queueSize × W_COUNT)
     *       + (maxWaitSec × W_WAIT)
     *       + (agingBonus if starvationCounter > threshold)
     *       + (emergency bonus if ambulance present)
     */
    public double computeScore(Lane lane) {
        int    count     = lane.queueSize();
        double wait      = lane.getMaxWaitingSeconds();
        int    starvation = lane.getStarvationCounter();
        // FIX: ambulance priority (check entire queue, not just front)
        boolean emergency = lane.containsEmergency();

        double score = (count * W_COUNT) + (wait * W_WAIT);

        // Aging bonus – grows with starvation to prevent indefinite waiting
        if (starvation > STARVATION_THRESHOLD) {
            score += (starvation - STARVATION_THRESHOLD) * W_AGING;
        }

        // Emergency override
        if (emergency) {
            score += W_EMERGENCY;
        }

        // DS UPGRADE: Heap scoring (lane priority)
        score += getLanePriorityWeight(lane);

        return score;
    }

    /**
     * Computes adaptive green duration for a lane based on its queue size.
     * More vehicles → longer green window.
     * // FEATURE: adaptive timing (greenTime = baseTime + (vehicleCount * factor))
     */
    public double computeGreenDuration(Lane lane) {
        double duration = BASE_GREEN + (lane.queueSize() * SECONDS_PER_VEHICLE);
        return Math.min(duration, MAX_GREEN);
    }

    /** Returns the cached score for the given lane (computed during last selection round). */
    public double getCachedScore(Lane lane) {
        return scoreCache.getOrDefault(lane, 0.0);
    }
}
