package org.openstreetmap.josm.plugins.maprotate;

import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;

import javax.swing.JComponent;

/**
 * The small compass shown on the map while the view is north-up. It lives directly
 * on the native MapView, so no other mouse events are affected.
 */
final class CompassComponent extends JComponent {

    private final MapRotateController controller;
    private boolean hovered;

    CompassComponent(MapRotateController controller) {
        this.controller = controller;
        setOpaque(false);
        setFocusable(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setToolTipText("<html><b>Компас</b><br>Потяните, чтобы повернуть карту.<br>"
                + "Колесо мыши — шаг 5°, двойной щелчок — север вверх.</html>");
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovered = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovered = false;
                repaint();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1) {
                    CompassComponent.this.controller.beginCompassDragFromChild(CompassComponent.this);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() >= 2) {
                    CompassComponent.this.controller.setAngle(0);
                }
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                int delta = e.getWheelRotation() < 0 ? 5 : -5;
                CompassComponent.this.controller.nudgeAngle(delta);
                e.consume();
            }
        };
        addMouseListener(mouse);
        addMouseWheelListener(mouse);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(CompassPainter.COMPONENT_SIZE, CompassPainter.COMPONENT_SIZE);
    }

    @Override
    public boolean contains(int x, int y) {
        return CompassPainter.hit(x, y, CompassPainter.COMPONENT_SIZE);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            double c = getWidth() / 2.0;
            CompassPainter.paint(g2, c, c, CompassPainter.RADIUS, controller.getAngle(), hovered);
        } finally {
            g2.dispose();
        }
    }
}
