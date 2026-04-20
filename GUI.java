import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.List;
import java.util.*;

/**
 * GUI.java
 * ─────────
 * Complete Java Swing simulation interface.
 *
 * Layout (BorderLayout):
 *   CENTER  – IntersectionPanel (custom-painted top-view of intersection)
 *   EAST    – StatsPanel        (real-time lane / signal data)
 *   SOUTH   – ControlPanel      (buttons, sliders, vehicle-add form)
 *
 * Rendering:
 *   ▸ IntersectionPanel overrides paintComponent() for all custom drawing.
 *
 * FIX: smooth animation — a dedicated javax.swing.Timer fires every ~16 ms
 *   (~60 FPS) to update animation state, fully DECOUPLED from the simulation
 *   control loop that runs on its own background thread.
 *
 * FIX: vehicle spacing — positions are computed per-frame using cumulative
 *   pixel offsets (vehicle length + gap), guaranteeing no overlapping and
 *   preserving FIFO visual order.
 *
 * FIX: ambulance priority — Scheduler now calls containsEmergency() instead
 *   of hasEmergencyVehicle(), so the LANE owning the ambulance is immediately
 *   scored highest and will be selected on the next scheduling round.
 *
 * FIX: rendering improvement — distinct shapes/colours for Bike, Car, Truck,
 *   Ambulance including a pulsing siren overlay on ambulances.
 */
public class GUI extends JFrame {

    // ─── Palette ─────────────────────────────────────────────────────────────

    private static final Color BG_DARK      = new Color(0x1A1A2E);
    private static final Color BG_PANEL     = new Color(0x16213E);
    private static final Color BG_CARD      = new Color(0x0F3460);
    private static final Color ACCENT       = new Color(0xE94560);
    private static final Color TEXT_PRIMARY  = new Color(0xEAEAEA);
    private static final Color TEXT_MUTED   = new Color(0x8A8A9A);
    private static final Color ROAD_COLOR   = new Color(0x2D2D3A);
    private static final Color ROAD_STRIPE  = new Color(0xFFD600);
    private static final Color GRASS_COLOR  = new Color(0x1B4332);

    // ─── References ──────────────────────────────────────────────────────────

    private final TrafficController controller;

    // FIX: smooth animation — single timer at ~60 FPS drives ALL animation
    private final javax.swing.Timer animationTimer;

    // ─── Sub-panels ──────────────────────────────────────────────────────────

    private IntersectionPanel intersectionPanel;
    private StatsPanel        statsPanel;
    private ControlPanel      controlPanel;

    // ─── Emergency alert state ────────────────────────────────────────────────

    private volatile boolean emergencyFlash = false;
    private volatile String  emergencyLane  = "";
    private int              flashCounter   = 0;

    // ─── Constructor ─────────────────────────────────────────────────────────

    public GUI(TrafficController controller) {
        this.controller = controller;

        controller.setListener(new TrafficController.UpdateListener() {
            @Override public void onUpdate() {
                // Stats refresh moved here; repaint is handled by animationTimer below
                SwingUtilities.invokeLater(() -> {
                    if (statsPanel != null) statsPanel.refresh();
                });
            }
            @Override public void onEmergencyAlert(String laneName) {
                emergencyLane  = laneName;
                emergencyFlash = true;
                flashCounter   = 0;
            }
            @Override public void onVehicleDequeued(Vehicle v) {
                if (intersectionPanel != null) {
                    intersectionPanel.addCrossingVehicle(v);
                }
            }
        });

        buildFrame();

        // UI UPGRADE: smooth animation — single 16 ms timer (~60 FPS) drives all
        // vehicle position interpolation AND repaints. Simulation logic is
        // NOT called here; it runs independently on its own thread.
        animationTimer = new javax.swing.Timer(16, e -> {
            if (intersectionPanel != null) {
                intersectionPanel.stepAnimation();   // advance lerp positions
                intersectionPanel.repaint();          // then redraw
            }
            if (emergencyFlash) {
                flashCounter++;
                if (flashCounter > 120) emergencyFlash = false; // ~2 s at 60 fps
            }
        });
        animationTimer.setCoalesce(true);   // skip queued ticks instead of piling up
        animationTimer.start();
    }

    // ─── Frame Setup ─────────────────────────────────────────────────────────

    private void buildFrame() {
        setTitle("🚦 Smart Traffic Signal Control Simulator");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout(0, 0));
        getContentPane().setBackground(BG_DARK);

        intersectionPanel = new IntersectionPanel();
        statsPanel        = new StatsPanel();
        controlPanel      = new ControlPanel();

        add(intersectionPanel, BorderLayout.CENTER);
        add(statsPanel,        BorderLayout.EAST);
        add(controlPanel,      BorderLayout.SOUTH);

        setPreferredSize(new Dimension(1200, 820));
        pack();
        setLocationRelativeTo(null);
        setVisible(true);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  INTERSECTION PANEL – custom painting
    // ══════════════════════════════════════════════════════════════════════════

    class IntersectionPanel extends JPanel {

        // FIX: vehicle spacing — per-lane animated pixel offsets stored in a
        //   list (one entry per visible vehicle). Updated each animation frame
        //   via stepAnimation(), NOT inside paintComponent().
        //
        //   Each value is the animated pixel distance of the vehicle FROM the
        //   stop-line (positive = farther away from intersection).
        private final Map<String, double[]> animOffsets = new LinkedHashMap<>();

        // How many vehicle slots we track per lane
        private static final int MAX_SLOTS = 10;
        
        // FEATURE: routing intersection path list
        private final List<ActiveVehicle> crossingVehicles = new ArrayList<>();

        class ActiveVehicle {
            Vehicle vehicle;
            double progress; // 0.0 to 1.0
            
            ActiveVehicle(Vehicle v) {
                this.vehicle = v;
                this.progress = 0.0;
            }
        }

        // FIX: vehicle spacing — constants for spacing algorithm
        private static final int SAFETY_GAP = 6;     // px gap between vehicles
        private static final double LERP_SPEED = 0.08; // interpolation factor per frame

        IntersectionPanel() {
            setBackground(BG_DARK);
            setPreferredSize(new Dimension(750, 700));

            for (Lane.Direction d : Lane.Direction.values()) {
                animOffsets.put(d.name(), new double[MAX_SLOTS]);
            }
        }

        // ── Animation step (called by Timer, NOT paintComponent) ──────────────
        
        public void addCrossingVehicle(Vehicle v) {
            crossingVehicles.add(new ActiveVehicle(v));
        }

        /**
         * UI UPGRADE: smooth animation — advances per-vehicle pixel offsets using
         * lerp each frame. This is the sole source of motion; paintComponent
         * only reads these values.
         */
        void stepAnimation() {
            List<Lane> lanes = controller.getLanes();
            for (Lane lane : lanes) {
                List<Vehicle> snap = lane.getQueueSnapshot();
                double[] offsets    = animOffsets.get(lane.getName());
                boolean  green      = lane.isGreen();

                // FIX: vehicle spacing — compute target offset for each slot
                // using cumulative vehicle lengths + safety gap.
                int cumulative = 0;
                for (int i = 0; i < MAX_SLOTS; i++) {
                    if (i < snap.size()) {
                        Vehicle v  = snap.get(i);
                        int halfLen = v.getType().getLength() / 2;

                        // Front vehicle's target: stops just past stop-line when red,
                        // drives toward 0 (and off-screen) when green.
                        // FINAL FIX: overlap
                        // Back vehicles stack up behind with proper physical spacing.
                        int target;
                        if (green) {
                            // Move toward centre (0 = at intersection); front exits first
                            target = cumulative;   // green: collapse toward 0
                        } else {
                            // Queue up: each vehicle parks at cumulative offset from stop-line
                            target = cumulative + halfLen + SAFETY_GAP;
                        }

                        // FIX: smooth animation — lerp current toward target
                        offsets[i] += (target - offsets[i]) * LERP_SPEED;
                        if (Math.abs(offsets[i] - target) < 0.5) offsets[i] = target;

                        // Next vehicle parks behind this one
                        cumulative += v.getType().getLength() + SAFETY_GAP;
                    } else {
                        // No vehicle in this slot → fade offset off-screen
                        offsets[i] += (600 - offsets[i]) * LERP_SPEED;
                    }
                }
            }
            
            // Move crossing vehicles
            Iterator<ActiveVehicle> it = crossingVehicles.iterator();
            while (it.hasNext()) {
                ActiveVehicle av = it.next();
                double speed = controller.getSimulationSpeed() * 0.02; // speed factor
                av.progress += speed;
                if (av.progress >= 1.0) {
                    it.remove();
                }
            }
        }

        // ── paintComponent ────────────────────────────────────────────────────

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,      RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING,         RenderingHints.VALUE_RENDER_QUALITY);

            int W = getWidth(), H = getHeight();
            int cx = W / 2, cy = H / 2;

            drawGrass(g2, W, H);
            drawRoads(g2, W, H, cx, cy);
            drawRoadMarkings(g2, W, H, cx, cy);
            drawStopLines(g2, W, H, cx, cy);
            drawTrafficLights(g2, W, H, cx, cy);
            drawVehicles(g2, W, H, cx, cy);
            drawCrossing(g2, cx, cy);
            drawLaneLabels(g2, W, H, cx, cy);
            drawScores(g2, W, H, cx, cy);

            if (emergencyFlash) drawEmergencyOverlay(g2, W, H);
            drawTitle(g2, W);
        }
        
        private void drawCrossing(Graphics2D g2, int cx, int cy) {
            for (ActiveVehicle av : crossingVehicles) {
                // Determine direction vector implicitly
                Lane.Direction srcDir = Lane.Direction.valueOf(av.vehicle.getSource().name());
                Lane.Direction dstDir = Lane.Direction.valueOf(av.vehicle.getDestination().name());
                
                int[] pSrc = offsetToScreen(srcDir, -ROAD_W/2, cx, cy);
                // FIX: overlap prevention — mapped exiting trajectories correctly adhere to standard Right Hand exiting shifts
                int[] pDst = offsetToScreenOutgoing(dstDir, 700, cx, cy); 
                
                double t = av.progress;
                
                // Bezier curve calculations mapping source -> center -> destination
                int curX = (int) (Math.pow(1 - t, 2) * pSrc[0] + 2 * (1 - t) * t * cx + Math.pow(t, 2) * pDst[0]);
                int curY = (int) (Math.pow(1 - t, 2) * pSrc[1] + 2 * (1 - t) * t * cy + Math.pow(t, 2) * pDst[1]);

                // Calculate derivative (velocity vector) for determining orientation
                double dx = 2 * (1 - t) * (cx - pSrc[0]) + 2 * t * (pDst[0] - cx);
                double dy = 2 * (1 - t) * (cy - pSrc[1]) + 2 * t * (pDst[1] - cy);
                
                // FIX: vehicle rotation — dynamically adjust sprite axis based entirely on dominant velocity vector!
                Lane.Direction visualOrientation;
                if (Math.abs(dx) > Math.abs(dy)) {
                    visualOrientation = (dx > 0) ? Lane.Direction.WEST : Lane.Direction.EAST; // West drives -> East, East drives -> West
                } else {
                    visualOrientation = (dy > 0) ? Lane.Direction.NORTH : Lane.Direction.SOUTH;
                }
                
                drawVehicleSprite(g2, curX, curY, av.vehicle.getType(), visualOrientation);
            }
        }

        // ── Grass background ─────────────────────────────────────────────────

        private void drawGrass(Graphics2D g2, int W, int H) {
            // Subtle gradient for the grass
            GradientPaint gp = new GradientPaint(0, 0, new Color(0x1B4332), W, H, new Color(0x152a25));
            g2.setPaint(gp);
            g2.fillRect(0, 0, W, H);
        }

        // ── Roads ─────────────────────────────────────────────────────────────
        // UI UPGRADE: lane system

        private static final int ROAD_W = 110;

        private void drawRoads(Graphics2D g2, int W, int H, int cx, int cy) {
            // Drop shadow
            g2.setColor(new Color(0x11111A));
            g2.fillRect(0, cy - ROAD_W / 2 + 5, W, ROAD_W);
            g2.fillRect(cx - ROAD_W / 2 + 5, 0, ROAD_W, H);

            g2.setColor(ROAD_COLOR);
            g2.fillRect(0, cy - ROAD_W / 2, W, ROAD_W);
            g2.fillRect(cx - ROAD_W / 2, 0, ROAD_W, H);

            // Highlight edges
            g2.setColor(new Color(0x404050));
            g2.drawLine(0, cy - ROAD_W / 2, W, cy - ROAD_W / 2);
            g2.drawLine(cx - ROAD_W / 2, 0, cx - ROAD_W / 2, H);
        }

        // ── Road markings ────────────────────────────────────────────────────

        private void drawRoadMarkings(Graphics2D g2, int W, int H, int cx, int cy) {
            g2.setColor(ROAD_STRIPE);
            float[] dash = {18f, 14f};
            g2.setStroke(new BasicStroke(2, BasicStroke.CAP_BUTT,
                    BasicStroke.JOIN_MITER, 10, dash, 0));
            g2.drawLine(0, cy, W, cy);
            g2.drawLine(cx, 0, cx, H);
            g2.setStroke(new BasicStroke(1));
        }

        // ── Stop lines ───────────────────────────────────────────────────────

        private void drawStopLines(Graphics2D g2, int W, int H, int cx, int cy) {
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(2.5f));
            int hw = ROAD_W / 2;
            // North stop-line
            g2.drawLine(cx - hw, cy - hw - 2, cx, cy - hw - 2);
            // South stop-line
            g2.drawLine(cx, cy + hw + 2, cx + hw, cy + hw + 2);
            // East stop-line
            g2.drawLine(cx + hw + 2, cy - hw, cx + hw + 2, cy);
            // West stop-line
            g2.drawLine(cx - hw - 2, cy, cx - hw - 2, cy + hw);
            g2.setStroke(new BasicStroke(1));
        }

        // ── Traffic light boxes ───────────────────────────────────────────────
        // UI UPGRADE: signal design

        private void drawTrafficLights(Graphics2D g2, int W, int H, int cx, int cy) {
            for (Lane lane : controller.getLanes()) {
                int[] pos = lightPos(lane.getDirection(), cx, cy);
                drawLightBox(g2, pos[0], pos[1], lane.getState(), lane.getDirection());
            }
        }

        private void drawLightBox(Graphics2D g2, int x, int y, Signal.State state, Lane.Direction dir) {
            int bw = 22, bh = 60;
            g2.setColor(new Color(0, 0, 0, 100));
            g2.fillRoundRect(x + 4, y + 4, bw, bh, 6, 6);
            g2.setColor(new Color(0x263238));
            g2.fillRoundRect(x, y, bw, bh, 6, 6);
            g2.setColor(new Color(0x37474F));
            g2.drawRoundRect(x, y, bw, bh, 6, 6);

            int bx = x + bw / 2;
            int redY = y + 11, yellowY = y + 30, greenY = y + 49;

            g2.setColor(state == Signal.State.RED    ? new Color(0xF44336) : new Color(0x3E1010));
            g2.fillOval(bx - 7, redY - 7, 14, 14);
            g2.setColor(state == Signal.State.YELLOW ? new Color(0xFFD600) : new Color(0x3E3000));
            g2.fillOval(bx - 7, yellowY - 7, 14, 14);
            g2.setColor(state == Signal.State.GREEN  ? new Color(0x00E676) : new Color(0x003010));
            g2.fillOval(bx - 7, greenY - 7, 14, 14);

            if (state == Signal.State.GREEN)  drawGlow(g2, bx, greenY,  new Color(0x00E676), 7);
            else if (state == Signal.State.RED)    drawGlow(g2, bx, redY,    new Color(0xF44336), 7);
            else if (state == Signal.State.YELLOW) drawGlow(g2, bx, yellowY, new Color(0xFFD600), 7);
        }

        private void drawGlow(Graphics2D g2, int cx, int cy, Color base, int r) {
            for (int i = 3; i >= 1; i--) {
                g2.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), 25 * i));
                g2.fillOval(cx - r - i * 3, cy - r - i * 3,
                        (r + i * 3) * 2, (r + i * 3) * 2);
            }
        }

        private int[] lightPos(Lane.Direction d, int cx, int cy) {
            switch (d) {
                case NORTH: return new int[]{cx + ROAD_W / 2 + 8,  cy - ROAD_W / 2 - 80};
                case SOUTH: return new int[]{cx - ROAD_W / 2 - 32, cy + ROAD_W / 2 + 20};
                case EAST:  return new int[]{cx + ROAD_W / 2 + 8,  cy + ROAD_W / 2 + 20};
                case WEST:  return new int[]{cx - ROAD_W / 2 - 32, cy - ROAD_W / 2 - 80};
                default:    return new int[]{0, 0};
            }
        }

        // ── Vehicles ─────────────────────────────────────────────────────────

        private void drawVehicles(Graphics2D g2, int W, int H, int cx, int cy) {
            for (Lane lane : controller.getLanes()) {
                drawLaneVehicles(g2, lane, cx, cy);
            }
        }

        /**
         * FIX: vehicle spacing — draws each vehicle at its animated pixel
         * offset from the stop-line, computed by stepAnimation() each frame.
         * Vehicles never overlap because each offset accounts for the physical
         * length of every vehicle ahead of it in the queue.
         */
        private void drawLaneVehicles(Graphics2D g2, Lane lane, int cx, int cy) {
            List<Vehicle> snap    = lane.getQueueSnapshot();
            double[]      offsets = animOffsets.get(lane.getName());

            int count = Math.min(snap.size(), MAX_SLOTS);
            for (int i = 0; i < count; i++) {
                Vehicle v      = snap.get(i);
                double  offset = offsets[i];

                // Convert the scalar offset to (x, y) screen coordinates
                int[] pos = offsetToScreen(lane.getDirection(), (int) offset, cx, cy);
                drawVehicleSprite(g2, pos[0], pos[1], v.getType(), lane.getDirection());
            }
        }

        /**
         * FIX: vehicle spacing — converts a direction + pixel offset to a
         * screen (x, y) position. The offset grows AWAY from the intersection
         * (positive = farther from centre).
         */
        private int[] offsetToScreen(Lane.Direction dir, int offset, int cx, int cy) {
            int hw       = ROAD_W / 2;
            int laneShift = 22;   // shift within the half-road so vehicles stay in lane

            switch (dir) {
                // NORTH lane drives SOUTH (downward): vehicles sit ABOVE the intersection
                case NORTH: return new int[]{cx - laneShift, cy - hw - 10 - offset};
                // SOUTH lane drives NORTH (upward): vehicles sit BELOW the intersection
                case SOUTH: return new int[]{cx + laneShift, cy + hw + 10 + offset};
                // EAST lane drives WEST (leftward): vehicles sit to the RIGHT
                case EAST:  return new int[]{cx + hw + 10 + offset, cy - laneShift};
                // WEST lane drives EAST (rightward): vehicles sit to the LEFT
                case WEST:  return new int[]{cx - hw - 10 - offset, cy + laneShift};
                default:    return new int[]{cx, cy};
            }
        }
        
        /**
         * FIX: lane alignment — Exiting vehicles use mirrored lane shifts to maintain
         * proper right-hand alignment when entering outbound lanes.
         */
        private int[] offsetToScreenOutgoing(Lane.Direction dir, int offset, int cx, int cy) {
            int hw       = ROAD_W / 2;
            int laneShift = -22;   

            switch (dir) {
                case NORTH: return new int[]{cx - laneShift, cy - hw - 10 - offset};
                case SOUTH: return new int[]{cx + laneShift, cy + hw + 10 + offset};
                case EAST:  return new int[]{cx + hw + 10 + offset, cy - laneShift};
                case WEST:  return new int[]{cx - hw - 10 - offset, cy + laneShift};
                default:    return new int[]{cx, cy};
            }
        }

        // ── Vehicle sprite renderer ───────────────────────────────────────────

        /**
         * FIX: rendering improvement — each vehicle type is rendered with a
         * distinct size, colour, and shape for immediate visual identification.
         */
        private void drawVehicleSprite(Graphics2D g2, int x, int y,
                                       Vehicle.VehicleType type, Lane.Direction dir) {

            boolean horiz = (dir == Lane.Direction.EAST || dir == Lane.Direction.WEST);

            // FIX: rendering improvement — dimensions pulled from VehicleType.getLength()
            int len = type.getLength();
            int vw = horiz ? len       : len - 10;
            int vh = horiz ? len - 10  : len;

            // Clamp minimum visual thickness
            if (vw < 10) vw = 10;
            if (vh < 10) vh = 10;

            // Drop shadow
            g2.setColor(new Color(0, 0, 0, 70));
            g2.fillRoundRect(x - vw / 2 + 4, y - vh / 2 + 4, vw, vh, 6, 6);

            // ── Type-specific body colour ──────────────────────────────────
            Color bodyColor;
            switch (type) {
                case BIKE:      bodyColor = new Color(0x4FC3F7); break; // sky blue
                case CAR:       bodyColor = new Color(0x9575CD); break; // purple
                case TRUCK:     bodyColor = new Color(0xFF8A65); break; // deep orange
                case AMBULANCE: bodyColor = new Color(0xFFFFFF); break; // white
                default:        bodyColor = Color.LIGHT_GRAY;
            }

            // Body
            g2.setColor(bodyColor);
            g2.fillRoundRect(x - vw / 2, y - vh / 2, vw, vh, 6, 6);
            g2.setColor(bodyColor.darker().darker());
            g2.setStroke(new BasicStroke(1.5f));
            g2.drawRoundRect(x - vw / 2, y - vh / 2, vw, vh, 6, 6);
            g2.setStroke(new BasicStroke(1));

            // ── Type-specific interior detail ─────────────────────────────
            switch (type) {

                case BIKE: {
                    // Narrow – just draw a wheel circle
                    g2.setColor(bodyColor.darker());
                    if (horiz) {
                        g2.fillOval(x - vw / 2 + 2, y - 4, 8, 8);
                        g2.fillOval(x + vw / 2 - 10, y - 4, 8, 8);
                    } else {
                        g2.fillOval(x - 4, y - vh / 2 + 2, 8, 8);
                        g2.fillOval(x - 4, y + vh / 2 - 10, 8, 8);
                    }
                    break;
                }

                case CAR: {
                    // Windshield + roof cabin
                    int cw = horiz ? vw - 10 : vw - 4;
                    int ch = horiz ? vh - 4  : vh - 10;
                    g2.setColor(bodyColor.brighter());
                    g2.fillRoundRect(x - cw / 2, y - ch / 2, cw, ch, 4, 4);
                    // Windshield tint
                    g2.setColor(new Color(0x1E88E5, true));
                    drawWindshield(g2, x, y, vw, vh, dir);
                    break;
                }

                case TRUCK: {
                    // Cab at front, flat bed at back
                    g2.setColor(bodyColor.darker());
                    if (horiz) {
                        // Cab is left portion when facing left (EAST lane)
                        int cabW = vw / 3;
                        g2.fillRoundRect(x + vw / 2 - cabW - 2, y - vh / 2 + 2, cabW, vh - 4, 4, 4);
                    } else {
                        int cabH = vh / 3;
                        g2.fillRoundRect(x - vw / 2 + 2, y + vh / 2 - cabH - 2, vw - 4, cabH, 4, 4);
                    }
                    // Windows on cab
                    g2.setColor(new Color(0x1E88E5));
                    drawWindshield(g2, x, y, vw, vh, dir);
                    break;
                }

                case AMBULANCE: {
                    // FIX: rendering improvement — white body, red stripe, cross symbol
                    // Red side stripe
                    g2.setColor(new Color(0xE53935));
                    if (horiz) {
                        g2.fillRect(x - vw / 2, y - 3, vw, 6);
                    } else {
                        g2.fillRect(x - 3, y - vh / 2, 6, vh);
                    }

                    // Windshield
                    g2.setColor(new Color(0x1E88E5));
                    drawWindshield(g2, x, y, vw, vh, dir);

                    // Red cross symbol (clear + bold)
                    g2.setColor(new Color(0xE53935));
                    g2.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.drawLine(x - 5, y, x + 5, y);      // horizontal bar
                    g2.drawLine(x, y - 5, x, y + 5);      // vertical bar
                    g2.setStroke(new BasicStroke(1));

                    // FIX: rendering improvement — pulsing siren glow (alternating red/blue)
                    long now = System.currentTimeMillis();
                    boolean pulse = (now / 200) % 2 == 0;
                    Color sirenColor = pulse
                            ? new Color(255, 0, 0, 110)
                            : new Color(30, 80, 255, 110);
                    g2.setColor(sirenColor);
                    g2.fillOval(x - 14, y - 14, 28, 28);
                    break;
                }
            }

            // Head and tail lights (all types except bike)
            if (type != Vehicle.VehicleType.BIKE) {
                g2.setColor(new Color(0xFFF59D));
                g2.setColor(Color.RED);
                drawLights(g2, x, y, vw, vh, dir);
            }
        }

        /** Draw directional windshield polygon. */
        private void drawWindshield(Graphics2D g2, int x, int y, int vw, int vh, Lane.Direction dir) {
            switch (dir) {
                case NORTH: // vehicle travels downward; front is south
                    g2.fillPolygon(new int[]{x - 5, x + 5, x + 7, x - 7},
                                   new int[]{y + 1, y + 1, y + vh / 2 - 4, y + vh / 2 - 4}, 4);
                    break;
                case SOUTH: // vehicle travels upward; front is north
                    g2.fillPolygon(new int[]{x - 5, x + 5, x + 7, x - 7},
                                   new int[]{y - 1, y - 1, y - vh / 2 + 4, y - vh / 2 + 4}, 4);
                    break;
                case EAST: // vehicle travels westward; front is west
                    g2.fillPolygon(new int[]{x - 1, x - 1, x - vw / 2 + 4, x - vw / 2 + 4},
                                   new int[]{y - 5, y + 5, y + 7, y - 7}, 4);
                    break;
                case WEST: // vehicle travels eastward; front is east
                    g2.fillPolygon(new int[]{x + 1, x + 1, x + vw / 2 - 4, x + vw / 2 - 4},
                                   new int[]{y - 5, y + 5, y + 7, y - 7}, 4);
                    break;
            }
        }

        /** Draw head/tail lights based on direction of travel. */
        private void drawLights(Graphics2D g2, int x, int y, int vw, int vh, Lane.Direction dir) {
            Color headlight = new Color(0xFFF8DC);
            Color taillight = Color.RED;

            switch (dir) {
                case NORTH: // front = bottom
                    g2.setColor(headlight);
                    g2.fillOval(x - 5, y + vh / 2 - 4, 4, 4);
                    g2.fillOval(x + 1, y + vh / 2 - 4, 4, 4);
                    g2.setColor(taillight);
                    g2.fillRect(x - 5, y - vh / 2, 3, 3);
                    g2.fillRect(x + 2, y - vh / 2, 3, 3);
                    break;
                case SOUTH: // front = top
                    g2.setColor(headlight);
                    g2.fillOval(x - 5, y - vh / 2, 4, 4);
                    g2.fillOval(x + 1, y - vh / 2, 4, 4);
                    g2.setColor(taillight);
                    g2.fillRect(x - 5, y + vh / 2 - 3, 3, 3);
                    g2.fillRect(x + 2, y + vh / 2 - 3, 3, 3);
                    break;
                case EAST: // front = left
                    g2.setColor(headlight);
                    g2.fillOval(x - vw / 2, y - 5, 4, 4);
                    g2.fillOval(x - vw / 2, y + 1, 4, 4);
                    g2.setColor(taillight);
                    g2.fillRect(x + vw / 2 - 3, y - 5, 3, 3);
                    g2.fillRect(x + vw / 2 - 3, y + 2, 3, 3);
                    break;
                case WEST: // front = right
                    g2.setColor(headlight);
                    g2.fillOval(x + vw / 2 - 4, y - 5, 4, 4);
                    g2.fillOval(x + vw / 2 - 4, y + 1, 4, 4);
                    g2.setColor(taillight);
                    g2.fillRect(x - vw / 2, y - 5, 3, 3);
                    g2.fillRect(x - vw / 2, y + 2, 3, 3);
                    break;
            }
        }

        // ── Lane labels ───────────────────────────────────────────────────────
        // FINAL FIX: safe anchor zones — each direction gets a fixed safe rect,
        // text is clamped inside panel bounds, drawn with a dark backdrop so it
        // is always readable regardless of what is underneath.

        /** Shared line heights for the 3-row congestion block. */
        private static final int LBL_ROW0 = 0;   // direction name
        private static final int LBL_ROW1 = 16;  // Vehicles: X
        private static final int LBL_ROW2 = 32;  // Congestion: ...
        private static final int LBL_PAD  = 5;   // backdrop padding

        private void drawLaneLabels(Graphics2D g2, int W, int H, int cx, int cy) {
            // FINAL FIX: north/south visibility — text antialiasing ON
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            for (Lane lane : controller.getLanes()) {
                int count = lane.queueSize();

                // Congestion level + colour
                String congestionLevel;
                Color  congColor;
                if (count <= 5) {
                    congestionLevel = "LOW";
                    congColor = new Color(0x66BB6A);
                } else if (count <= 10) {
                    congestionLevel = "MEDIUM";
                    congColor = new Color(0xFFA726);
                } else {
                    congestionLevel = "HIGH";
                    congColor = new Color(0xEF5350);
                }

                // Direction name colour
                Color nameColor;
                if      (lane.isGreen())               nameColor = new Color(0x00E676);
                else if (lane.containsEmergency())     nameColor = new Color(0xF44336);
                else                                   nameColor = TEXT_PRIMARY;

                // FINAL FIX: safe anchor zones — compute safe top-left anchor
                int[] anchor = safeLabelAnchor(lane.getDirection(), cx, cy, W, H);
                int ax = anchor[0]; // centre-x for text
                int ay = anchor[1]; // top-y of the label block

                // Build text strings
                String nameStr  = lane.getName();
                String vehStr   = "Vehicles: " + count;
                String congStr  = "Congestion: " + congestionLevel;

                // Measure widest string for backdrop
                g2.setFont(new Font("SansSerif", Font.BOLD, 13));
                FontMetrics fmB = g2.getFontMetrics();
                g2.setFont(new Font("SansSerif", Font.PLAIN, 12));
                FontMetrics fmP = g2.getFontMetrics();
                g2.setFont(new Font("SansSerif", Font.BOLD, 11));
                FontMetrics fmS = g2.getFontMetrics();

                int w0 = fmB.stringWidth(nameStr);
                int w1 = fmP.stringWidth(vehStr);
                int w2 = fmS.stringWidth(congStr);
                int maxW = Math.max(w0, Math.max(w1, w2));

                // FINAL FIX: no clipping — backdrop rect clamped to panel bounds
                int bx = ax - maxW / 2 - LBL_PAD;
                int by = ay - LBL_PAD;
                int bw = maxW + LBL_PAD * 2;
                int bh = LBL_ROW2 + fmS.getAscent() + LBL_PAD * 2;

                // Clamp so backdrop never leaves the panel
                bx = Math.max(2, Math.min(bx, W - bw - 2));
                by = Math.max(2, Math.min(by, H - bh - 2));

                // Semi-transparent dark backdrop
                g2.setColor(new Color(0x0F1A2E, true));
                // Use hex alpha: 0xCC = 204 ≈ 80% opacity
                g2.setColor(new Color(15, 26, 46, 200));
                g2.fillRoundRect(bx, by, bw, bh, 8, 8);
                g2.setColor(new Color(80, 100, 140, 180));
                g2.drawRoundRect(bx, by, bw, bh, 8, 8);

                // Re-derive centreX from clamped backdrop
                int centreX = bx + bw / 2;

                // Row 0 — direction name
                g2.setFont(new Font("SansSerif", Font.BOLD, 13));
                g2.setColor(nameColor);
                FontMetrics fm0 = g2.getFontMetrics();
                g2.drawString(nameStr,
                        centreX - fm0.stringWidth(nameStr) / 2,
                        by + LBL_PAD + fm0.getAscent());

                // Row 1 — Vehicles count
                g2.setFont(new Font("SansSerif", Font.PLAIN, 12));
                g2.setColor(TEXT_PRIMARY);
                FontMetrics fm1 = g2.getFontMetrics();
                g2.drawString(vehStr,
                        centreX - fm1.stringWidth(vehStr) / 2,
                        by + LBL_PAD + fm0.getAscent() + LBL_ROW1);

                // Row 2 — Congestion
                g2.setFont(new Font("SansSerif", Font.BOLD, 11));
                g2.setColor(congColor);
                FontMetrics fm2 = g2.getFontMetrics();
                g2.drawString(congStr,
                        centreX - fm2.stringWidth(congStr) / 2,
                        by + LBL_PAD + fm0.getAscent() + LBL_ROW2);
            }
        }

        /**
         * FINAL FIX: safe anchor zones — returns {centreX, topY} for the
         * congestion label block for each direction.
         * All positions are computed relative to panel size so they scale
         * gracefully and never clip at any common window size.
         *
         * NORTH → top-left quadrant, well above the road, never less than y=8
         * SOUTH → bottom-right quadrant, well below the road, never past H-90
         * EAST  → right side, above centre-line, clear of road edge
         * WEST  → left side, below centre-line, clear of road edge
         */
        private int[] safeLabelAnchor(Lane.Direction d, int cx, int cy, int W, int H) {
            int hw = ROAD_W / 2;
            // block height ≈ 50 px; keep at least 8 px margin on each edge
            final int BLOCK_H  = 50;
            final int MARGIN   = 8;

            switch (d) {
                case NORTH: {
                    // FINAL FIX: north/south visibility
                    // Centre-X in the left half of the panel (vehicles are in left sub-lane)
                    int centreX = cx - hw - 60;
                    centreX = Math.max(70, Math.min(centreX, cx - hw - 10));
                    // Top-Y: well above the road, clamped so block fits
                    int topY = Math.max(MARGIN, cy - hw - 90);
                    return new int[]{centreX, topY};
                }
                case SOUTH: {
                    // FINAL FIX: north/south visibility
                    // Centre-X in the right half (south vehicles are in right sub-lane)
                    int centreX = cx + hw + 60;
                    centreX = Math.max(cx + hw + 10, Math.min(centreX, W - 70));
                    // Top-Y: below the road, clamped so block does not go off bottom
                    int topY = cy + hw + 20;
                    topY = Math.min(topY, H - BLOCK_H - MARGIN);
                    return new int[]{centreX, topY};
                }
                case EAST: {
                    // Right of panel, above the horizontal road centre
                    int centreX = W - 70;
                    int topY    = Math.max(MARGIN, cy - hw - 80);
                    return new int[]{centreX, topY};
                }
                case WEST: {
                    // Left of panel, below the horizontal road centre
                    int centreX = 70;
                    int topY    = Math.min(cy + hw + 20, H - BLOCK_H - MARGIN);
                    return new int[]{centreX, topY};
                }
                default: return new int[]{cx, cy};
            }
        }

        // ── Score display ─────────────────────────────────────────────────────
        // FINAL FIX: score positions offset so they don't overlap congestion blocks

        private void drawScores(Graphics2D g2, int W, int H, int cx, int cy) {
            Scheduler sch = controller.getScheduler();
            g2.setFont(new Font("Monospaced", Font.PLAIN, 10));
            g2.setColor(TEXT_MUTED);
            List<Lane> lanes = controller.getLanes();
            int hw = ROAD_W / 2;
            // N → below its congestion block  S → above its congestion block
            // E → below its congestion block  W → above its congestion block
            int[] sx = {
                cx - hw - 60,          // NORTH  (same centreX as congestion block)
                cx + hw + 60,          // SOUTH
                W - 70,                // EAST
                70                     // WEST
            };
            int[] sy = {
                Math.max(14, cy - hw - 90) + 55,   // NORTH: just below its block
                Math.min(cy + hw + 20, H - 60) + 55, // SOUTH: just below its block
                Math.max(14, cy - hw - 80) + 55,    // EAST
                Math.min(cy + hw + 20, H - 60) + 55 // WEST
            };
            int i = 0;
            for (Lane lane : lanes) {
                FontMetrics fm = g2.getFontMetrics();
                String s = String.format("Score: %.1f", sch.getCachedScore(lane));
                g2.drawString(s, sx[i] - fm.stringWidth(s) / 2, sy[i]);
                i++;
            }
        }

        // ── Emergency overlay ─────────────────────────────────────────────────

        private void drawEmergencyOverlay(Graphics2D g2, int W, int H) {
            float alpha = 0.22f * (float) Math.abs(Math.sin(System.currentTimeMillis() / 150.0));
            g2.setColor(new Color(1f, 0f, 0f, alpha));
            g2.fillRect(0, 0, W, H);

            g2.setColor(new Color(0xF44336));
            g2.setFont(new Font("SansSerif", Font.BOLD, 16));
            drawCentredString(g2, "🚨 EMERGENCY: " + emergencyLane + " – AMBULANCE DETECTED", W / 2, 48);
        }

        // ── Title bar ─────────────────────────────────────────────────────────

        private void drawTitle(Graphics2D g2, int W) {
            g2.setFont(new Font("SansSerif", Font.BOLD, 15));
            g2.setColor(ACCENT);
            drawCentredString(g2,
                    "SMART TRAFFIC SIGNAL CONTROL SIMULATOR  |  Phase: "
                            + controller.getCurrentPhase()
                            + "  |  Cycles: " + controller.getTotalSignalCycles(),
                    W / 2, getHeight() - 10);
        }

        private void drawCentredString(Graphics2D g2, String s, int x, int y) {
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(s, x - fm.stringWidth(s) / 2, y);
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  STATS PANEL
    // ══════════════════════════════════════════════════════════════════════════

    class StatsPanel extends JPanel {

        private final JLabel   phaseLabel;
        private final JLabel   activeLaneLabel;
        private final JLabel   cyclesLabel;
        private final JLabel[] laneLabels   = new JLabel[4];
        private final JLabel[] signalLabels = new JLabel[4];
        private final JLabel[] queueLabels  = new JLabel[4];
        private final JLabel[] waitLabels   = new JLabel[4];
        private final JLabel[] passedLabels = new JLabel[4];
        private final JLabel[] avgWaitLabels= new JLabel[4];

        StatsPanel() {
            setBackground(BG_PANEL);
            setPreferredSize(new Dimension(270, 0));
            setBorder(new EmptyBorder(12, 12, 12, 12));
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));

            add(sectionHeader("📊 SYSTEM STATUS"));
            add(Box.createVerticalStrut(8));

            phaseLabel      = infoRow("Phase", "ALL_RED");
            activeLaneLabel = infoRow("Active Lane", "—");
            cyclesLabel     = infoRow("Signal Cycles", "0");

            add(Box.createVerticalStrut(14));
            add(sectionHeader("🚦 LANE DETAILS"));
            add(Box.createVerticalStrut(8));

            Lane.Direction[] dirs = Lane.Direction.values();
            for (int i = 0; i < 4; i++) {
                add(laneCard(dirs[i].name(), i));
                add(Box.createVerticalStrut(8));
            }

            add(Box.createVerticalGlue());
            add(sectionHeader("ℹ️  Algorithm"));
            add(Box.createVerticalStrut(6));
            add(algoNote());
        }

        private JLabel infoRow(String key, String val) {
            JLabel lbl = new JLabel(key + ": " + val);
            lbl.setForeground(TEXT_PRIMARY);
            lbl.setFont(new Font("SansSerif", Font.PLAIN, 13));
            lbl.setAlignmentX(LEFT_ALIGNMENT);
            add(lbl);
            return lbl;
        }

        private JPanel laneCard(String name, int idx) {
            JPanel card = new JPanel();
            card.setBackground(BG_CARD);
            card.setLayout(new GridLayout(5, 2, 4, 2));
            card.setBorder(BorderFactory.createCompoundBorder(
                    new RoundedBorder(8, new Color(0x233554)),
                    new EmptyBorder(6, 8, 6, 8)));
            card.setMaximumSize(new Dimension(260, 120));
            card.setAlignmentX(LEFT_ALIGNMENT);

            laneLabels[idx]    = cardRow(card, name, "");
            signalLabels[idx]  = cardRow(card, "Signal", "RED");
            queueLabels[idx]   = cardRow(card, "Queue", "0");
            waitLabels[idx]    = cardRow(card, "Wait", "0.0 s");
            passedLabels[idx]  = cardRow(card, "Passed", "0");
            avgWaitLabels[idx] = cardRow(card, "Avg Wait", "0.0 s");
            return card;
        }

        private JLabel cardRow(JPanel card, String key, String val) {
            JLabel k = new JLabel(key);
            k.setForeground(TEXT_MUTED);
            k.setFont(new Font("SansSerif", Font.PLAIN, 12));
            card.add(k);
            JLabel v = new JLabel(val);
            v.setForeground(TEXT_PRIMARY);
            v.setFont(new Font("SansSerif", Font.BOLD, 12));
            card.add(v);
            return v;
        }

        private JLabel sectionHeader(String text) {
            JLabel lbl = new JLabel(text);
            lbl.setForeground(ACCENT);
            lbl.setFont(new Font("SansSerif", Font.BOLD, 13));
            lbl.setAlignmentX(LEFT_ALIGNMENT);
            return lbl;
        }

        private JTextArea algoNote() {
            JTextArea ta = new JTextArea(
                    "Score = (count×3) + (wait×1.5)\n"
                  + "      + agingBonus + emergBonus\n"
                  + "MaxHeap selects winner lane.\n"
                  + "Aging prevents starvation.");
            ta.setForeground(TEXT_MUTED);
            ta.setBackground(BG_PANEL);
            ta.setFont(new Font("Monospaced", Font.PLAIN, 11));
            ta.setEditable(false);
            ta.setFocusable(false);
            ta.setAlignmentX(LEFT_ALIGNMENT);
            return ta;
        }

        void refresh() {
            phaseLabel.setText("Phase: " + controller.getCurrentPhase());
            Lane active = controller.getActiveLane();
            activeLaneLabel.setText("Active Lane: " + (active == null ? "—" : active.getName()));
            cyclesLabel.setText("Signal Cycles: " + controller.getTotalSignalCycles());

            List<Lane> lanes = controller.getLanes();
            for (int i = 0; i < lanes.size(); i++) {
                Lane lane = lanes.get(i);
                Signal.State st = lane.getState();
                signalLabels[i].setText(st.name());
                signalLabels[i].setForeground(
                        st == Signal.State.GREEN  ? new Color(0x00E676) :
                        st == Signal.State.YELLOW ? new Color(0xFFD600) :
                                                    new Color(0xF44336));
                queueLabels[i].setText(String.valueOf(lane.queueSize()));
                waitLabels[i].setText(String.format("%.1f s", lane.getMaxWaitingSeconds()));
                passedLabels[i].setText(String.valueOf(lane.getTotalVehiclesPassed()));
                avgWaitLabels[i].setText(String.format("%.1f s", lane.getAverageWaitSeconds()));
            }
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  CONTROL PANEL
    // ══════════════════════════════════════════════════════════════════════════

    class ControlPanel extends JPanel {

        private final JButton      startBtn;
        private final JButton      stopBtn;
        private final JComboBox<String>           directionCombo;
        private final JComboBox<String>           destCombo;
        private final JComboBox<Vehicle.VehicleType> typeCombo;
        private final JSlider      speedSlider;
        private final JLabel       speedLabel;

        ControlPanel() {
            setBackground(BG_PANEL);
            setBorder(new EmptyBorder(10, 14, 10, 14));
            setLayout(new FlowLayout(FlowLayout.LEFT, 14, 6));

            startBtn = styledButton("▶  Start", new Color(0x00897B));
            stopBtn  = styledButton("⏹  Stop",  new Color(0xC62828));
            stopBtn.setEnabled(false);
            add(startBtn);  add(stopBtn);  add(separator());

            add(label("From:"));
            directionCombo = new JComboBox<>(new String[]{"NORTH","SOUTH","EAST","WEST"});
            add(directionCombo);
            
            add(label("To:"));
            destCombo = new JComboBox<>(new String[]{"NORTH","SOUTH","EAST","WEST"});
            styleCombo(directionCombo);
            styleCombo(destCombo);
            add(destCombo);

            add(label("Type:"));
            typeCombo      = new JComboBox<>(Vehicle.VehicleType.values());
            styleCombo(typeCombo);
            add(typeCombo);

            JButton addBtn = styledButton("➕ Add", new Color(0x1565C0));
            add(addBtn); add(separator());

            add(label("Speed:"));
            speedLabel  = label("1.0×");
            speedSlider = new JSlider(25, 400, 100);
            styleSlider(speedSlider);
            add(speedSlider); add(speedLabel);

            // Listeners
            startBtn.addActionListener(e -> {
                controller.start();
                startBtn.setEnabled(false);
                stopBtn.setEnabled(true);
            });
            stopBtn.addActionListener(e -> {
                controller.stop();
                startBtn.setEnabled(true);
                stopBtn.setEnabled(false);
            });
            addBtn.addActionListener(e -> {
                String dir = (String) directionCombo.getSelectedItem();
                String dest = (String) destCombo.getSelectedItem();
                Vehicle.VehicleType type = (Vehicle.VehicleType) typeCombo.getSelectedItem();
                
                // FEATURE: manual input (user-driven spawning only)
                if (!dir.equals(dest)) {
                    controller.addVehicle(dir, type, dest);
                }
            });
            speedSlider.addChangeListener(e -> {
                double s = speedSlider.getValue() / 100.0;
                controller.setSimulationSpeed(s);
                speedLabel.setText(String.format("%.2f×", s));
            });
        }

        private JButton styledButton(String text, Color bg) {
            JButton btn = new JButton(text);
            btn.setBackground(bg);
            btn.setForeground(Color.WHITE);
            btn.setFont(new Font("SansSerif", Font.BOLD, 13));
            btn.setBorder(new EmptyBorder(7, 16, 7, 16));
            btn.setFocusPainted(false);
            btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            btn.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { btn.setBackground(bg.brighter()); }
                @Override public void mouseExited(MouseEvent e)  { btn.setBackground(bg); }
            });
            return btn;
        }

        private <T> void styleCombo(JComboBox<T> combo) {
            combo.setBackground(BG_CARD);
            combo.setForeground(TEXT_PRIMARY);
            combo.setFont(new Font("SansSerif", Font.PLAIN, 12));
        }

        private void styleSlider(JSlider slider) {
            slider.setBackground(BG_PANEL);
            slider.setForeground(ACCENT);
            slider.setPreferredSize(new Dimension(120, 26));
        }

        private JLabel label(String text) {
            JLabel lbl = new JLabel(text);
            lbl.setForeground(TEXT_PRIMARY);
            lbl.setFont(new Font("SansSerif", Font.PLAIN, 13));
            return lbl;
        }

        private JSeparator separator() {
            JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
            sep.setPreferredSize(new Dimension(1, 32));
            sep.setForeground(new Color(0x37474F));
            return sep;
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  HELPER: Rounded Border
    // ══════════════════════════════════════════════════════════════════════════

    static class RoundedBorder implements Border {
        private final int   radius;
        private final Color color;
        RoundedBorder(int radius, Color color) { this.radius = radius; this.color = color; }
        @Override public Insets getBorderInsets(Component c) { return new Insets(radius, radius, radius, radius); }
        @Override public boolean isBorderOpaque()            { return false; }
        @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.drawRoundRect(x, y, w - 1, h - 1, radius * 2, radius * 2);
        }
    }
}
