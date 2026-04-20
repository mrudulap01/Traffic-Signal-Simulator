import javax.swing.*;
import java.awt.*;

/**
 * Main.java
 * ──────────
 * Entry point for the Smart Traffic Signal Control Simulator.
 *
 * Responsibilities:
 *   1. Set the system Look-and-Feel (or Nimbus as fallback) for a modern UI.
 *   2. Apply global UI defaults for dark theme colours.
 *   3. Create the TrafficController (backend).
 *   4. Launch the GUI on the Swing Event Dispatch Thread (EDT).
 *
 * Run with:
 *   javac *.java
 *   java Main
 */
public class Main {

    public static void main(String[] args) {

        // ── 1. Set Look & Feel ─────────────────────────────────────────────────
        setLookAndFeel();

        // ── 2. Apply global dark-theme UI defaults ─────────────────────────────
        applyGlobalDefaults();

        // ── 3. Launch on the Swing EDT ─────────────────────────────────────────
        SwingUtilities.invokeLater(() -> {
            // Create controller (backend simulation engine)
            TrafficController controller = new TrafficController();

            // Create and show the GUI window
            new GUI(controller);

            System.out.println("==============================================");
            System.out.println("  Smart Traffic Signal Control Simulator");
            System.out.println("==============================================");
            System.out.println("  Press [Start] to begin the simulation.");
            System.out.println("  Use the controls to add vehicles or adjust");
            System.out.println("  traffic density and simulation speed.");
            System.out.println("==============================================");
        });
    }

    // ─── Look & Feel ──────────────────────────────────────────────────────────

    private static void setLookAndFeel() {
        // Try Nimbus first (much nicer than Metal/default)
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    return;
                }
            }
        } catch (Exception ignored) {}

        // Fallback to system L&F
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}
    }

    // ─── Global UI Defaults (dark theme base) ─────────────────────────────────

    private static void applyGlobalDefaults() {
        Color bg   = new Color(0x1A1A2E);
        Color fg   = new Color(0xEAEAEA);
        Color sel  = new Color(0xE94560);

        UIManager.put("Panel.background",           bg);
        UIManager.put("OptionPane.background",      bg);
        UIManager.put("OptionPane.messageForeground", fg);
        UIManager.put("Button.background",          new Color(0x0F3460));
        UIManager.put("Button.foreground",          fg);
        UIManager.put("ComboBox.background",        new Color(0x0F3460));
        UIManager.put("ComboBox.foreground",        fg);
        UIManager.put("ComboBox.selectionBackground", sel);
        UIManager.put("ComboBox.selectionForeground", fg);
        UIManager.put("Label.foreground",           fg);
        UIManager.put("Slider.foreground",          sel);
        UIManager.put("Slider.background",          bg);
        UIManager.put("ScrollPane.background",      bg);
        UIManager.put("Viewport.background",        bg);
        UIManager.put("TextArea.background",        bg);
        UIManager.put("TextArea.foreground",        new Color(0x8A8A9A));
    }
}
