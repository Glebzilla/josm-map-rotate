package org.openstreetmap.josm.plugins.maprotate;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

/**
 * Draws the small on-map compass. Used both by the native north-up compass button
 * and by the rotation overlay.
 */
final class CompassPainter {

    /** Size of the square component that hosts the compass (including shadow). */
    static final int COMPONENT_SIZE = 92;
    /** Visual radius of the compass circle. */
    static final double RADIUS = 36.0;
    /** Offset of the component from the top-right corner of the map. */
    static final int EDGE_OFFSET = 2;

    private static final Color NORTH_COLOR = new Color(0xD6, 0x45, 0x3D);
    private static final Color SOUTH_COLOR = new Color(0x59, 0x6A, 0x79);
    private static final Color TEXT_COLOR = new Color(0x2F, 0x3B, 0x45);
    private static final Color BORDER_COLOR = new Color(0x4B, 0x59, 0x66, 0xBB);
    private static final Color HOVER_COLOR = new Color(0x2D, 0x7C, 0xC8, 0xEE);
    private static final Font LETTER_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 11);

    private CompassPainter() {
    }

    static void paint(Graphics2D graphics, double cx, double cy, double radius, int angleDeg, boolean hovered) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            // soft shadow
            g.setColor(new Color(0, 0, 0, 46));
            g.fill(new Ellipse2D.Double(cx - radius + 1.0, cy - radius + 2.0, radius * 2.0, radius * 2.0));

            // badge
            g.setColor(new Color(255, 255, 255, 238));
            g.fill(new Ellipse2D.Double(cx - radius, cy - radius, radius * 2.0, radius * 2.0));
            g.setColor(new Color(0, 0, 0, 22));
            g.setStroke(new BasicStroke(1.0f));
            g.draw(new Ellipse2D.Double(cx - radius + 4.0, cy - radius + 4.0, radius * 2.0 - 8.0, radius * 2.0 - 8.0));
            g.setColor(hovered ? HOVER_COLOR : BORDER_COLOR);
            g.setStroke(new BasicStroke(hovered ? 1.8f : 1.25f));
            g.draw(new Ellipse2D.Double(cx - radius, cy - radius, radius * 2.0, radius * 2.0));

            // tick marks every 30 degrees
            g.setColor(new Color(0x4B, 0x59, 0x66, 96));
            g.setStroke(new BasicStroke(1.0f));
            for (int i = 0; i < 12; i++) {
                double bearing = Math.toRadians(angleDeg + i * 30.0);
                double sx = Math.sin(bearing);
                double sy = -Math.cos(bearing);
                boolean major = i % 3 == 0;
                double r1 = radius - (major ? 3.2 : 3.2);
                double r2 = radius - (major ? 0.8 : 1.8);
                g.draw(new java.awt.geom.Line2D.Double(cx + sx * r1, cy + sy * r1, cx + sx * r2, cy + sy * r2));
            }

            // needle
            double r = Math.toRadians(angleDeg);
            double nx = Math.sin(r);
            double ny = -Math.cos(r);
            double px = Math.cos(r);
            double py = Math.sin(r);
            double half = radius * 0.115;
            double northTip = radius * 0.60;
            double southTip = radius * 0.50;

            Path2D.Double south = new Path2D.Double();
            south.moveTo(cx - nx * southTip, cy - ny * southTip);
            south.lineTo(cx + px * half, cy + py * half);
            south.lineTo(cx - px * half, cy - py * half);
            south.closePath();
            g.setColor(SOUTH_COLOR);
            g.fill(south);
            g.setStroke(new BasicStroke(0.8f));
            g.setColor(new Color(0x3F, 0x4D, 0x5A));
            g.draw(south);

            Path2D.Double north = new Path2D.Double();
            north.moveTo(cx + nx * northTip, cy + ny * northTip);
            north.lineTo(cx + px * half, cy + py * half);
            north.lineTo(cx - px * half, cy - py * half);
            north.closePath();
            g.setColor(NORTH_COLOR);
            g.fill(north);
            g.setColor(new Color(0xA8, 0x32, 0x2C));
            g.draw(north);

            // hub
            g.setColor(Color.WHITE);
            g.fill(new Ellipse2D.Double(cx - 2.7, cy - 2.7, 5.4, 5.4));
            g.setColor(new Color(0x36, 0x43, 0x4F));
            g.setStroke(new BasicStroke(1.0f));
            g.draw(new Ellipse2D.Double(cx - 2.7, cy - 2.7, 5.4, 5.4));

            // cardinal letters, kept upright for readability
            g.setFont(LETTER_FONT);
            FontMetrics fm = g.getFontMetrics();
            double letterRadius = radius * 0.735;
            drawLetter(g, fm, "С", cx + nx * letterRadius, cy + ny * letterRadius, NORTH_COLOR);
            drawLetter(g, fm, "В", cx + px * letterRadius, cy + py * letterRadius, TEXT_COLOR);
            drawLetter(g, fm, "Ю", cx - nx * letterRadius, cy - ny * letterRadius, TEXT_COLOR);
            drawLetter(g, fm, "З", cx - px * letterRadius, cy - py * letterRadius, TEXT_COLOR);
        } finally {
            g.dispose();
        }
    }

    private static void drawLetter(Graphics2D g, FontMetrics fm, String text, double x, double y, Color color) {
        double tx = x - fm.stringWidth(text) / 2.0;
        double ty = y + (fm.getAscent() - fm.getDescent()) / 2.0;
        g.setColor(new Color(255, 255, 255, 150));
        g.drawString(text, (float) (tx + 0.6), (float) (ty + 0.6));
        g.setColor(color);
        g.drawString(text, (float) tx, (float) ty);
    }

    /** True if the point (relative to the component) is on the compass circle. */
    static boolean hit(double x, double y, int componentSize) {
        double c = componentSize / 2.0;
        double dx = x - c;
        double dy = y - c;
        double hitRadius = RADIUS + 2.0;
        return dx * dx + dy * dy <= hitRadius * hitRadius;
    }

    /** Top-right compass rectangle inside a map of the given size. */
    static java.awt.Rectangle rectFor(int mapWidth, int mapHeight) {
        int x = Math.max(0, mapWidth - COMPONENT_SIZE - EDGE_OFFSET);
        int y = EDGE_OFFSET;
        return new java.awt.Rectangle(x, y, COMPONENT_SIZE, COMPONENT_SIZE);
    }
}
