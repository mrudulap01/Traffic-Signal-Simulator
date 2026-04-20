import java.util.*;

/**
 * RouteGraph.java
 * ─────────────────
 * Implements Dijkstra's Algorithm for routing vehicles.
 * Models the intersection network (Sources -> Intersection Center -> Destinations).
 */
public class RouteGraph {

    public enum Node {
        NORTH, SOUTH, EAST, WEST, INTERSECTION
    }

    static class Edge {
        Node target;
        double weight;
        Edge(Node target, double weight) {
            this.target = target;
            this.weight = weight;
        }
    }

    private final Map<Node, List<Edge>> adjacencyList = new EnumMap<>(Node.class);

    public RouteGraph() {
        for (Node n : Node.values()) {
            adjacencyList.put(n, new ArrayList<>());
        }
        
        // Build graph: All directions feed into the intersection
        adjacencyList.get(Node.NORTH).add(new Edge(Node.INTERSECTION, 1.0));
        adjacencyList.get(Node.SOUTH).add(new Edge(Node.INTERSECTION, 1.0));
        adjacencyList.get(Node.EAST).add(new Edge(Node.INTERSECTION, 1.0));
        adjacencyList.get(Node.WEST).add(new Edge(Node.INTERSECTION, 1.0));

        // Intersection branches out to all directions
        adjacencyList.get(Node.INTERSECTION).add(new Edge(Node.NORTH, 1.0));
        adjacencyList.get(Node.INTERSECTION).add(new Edge(Node.SOUTH, 1.0));
        adjacencyList.get(Node.INTERSECTION).add(new Edge(Node.EAST, 1.0));
        adjacencyList.get(Node.INTERSECTION).add(new Edge(Node.WEST, 1.0));
    }

    /**
     * Update edge weight dynamically based on traffic congestion (queue sizes).
     */
    public void updateWeight(Node from, Node to, double newWeight) {
        for (Edge e : adjacencyList.get(from)) {
            if (e.target == to) {
                e.weight = newWeight;
            }
        }
    }

    /**
     * Dijkstra's Algorithm implementation to compute shortest path.
     */
    public List<Node> getShortestPath(Node source, Node destination) {
        Map<Node, Double> minDist = new EnumMap<>(Node.class);
        Map<Node, Node> previous = new EnumMap<>(Node.class);
        PriorityQueue<Node> pq = new PriorityQueue<>(Comparator.comparing(minDist::get));

        for (Node n : Node.values()) {
            minDist.put(n, Double.MAX_VALUE);
        }
        minDist.put(source, 0.0);
        pq.add(source);

        while (!pq.isEmpty()) {
            Node current = pq.poll();

            if (current == destination) break; // Found path

            for (Edge edge : adjacencyList.get(current)) {
                double newDist = minDist.get(current) + edge.weight;
                if (newDist < minDist.get(edge.target)) {
                    pq.remove(edge.target);
                    minDist.put(edge.target, newDist);
                    previous.put(edge.target, current);
                    pq.add(edge.target);
                }
            }
        }

        // Reconstruct path
        List<Node> path = new ArrayList<>();
        Node step = destination;
        if (previous.get(step) == null && source != destination) {
            return path; // no path
        }
        path.add(step);
        while (previous.containsKey(step)) {
            step = previous.get(step);
            path.add(step);
        }
        Collections.reverse(path);
        return path;
    }
}
