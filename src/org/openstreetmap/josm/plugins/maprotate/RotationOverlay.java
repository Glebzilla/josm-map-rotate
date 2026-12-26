package org.openstreetmap.josm.plugins.maprotate;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.beans.PropertyChangeListener;

import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;

import org.openstreetmap.josm.data.osm.visitor.paint.PaintColors;
import org.openstreetmap.josm.gui.MapScaler;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.tools.Logging;

/**
 * Covers the MapView while the map is rotated. It shows the image rendered by
 * {@link MapRotateController} and translates mouse events into the hidden virtual
 * (unrotated) MapView viewport.
 */
final class RotationOverlay extends JComponent {

    private static final String COMPASS_TOOLTIP = "<html><b>Компас</b><br>Потяните, чтобы повернуть карту.<br>"
            + "Колесо мыши — шаг 5°, двойной щелчок — север вверх.</html>";

    private final MapRotateController controller;
    private final MapView mapView;
    private final MapScaler scaleBar;
    private final PropertyChangeListener cursorListener = evt -> syncCursor();

    private BufferedImage mapImage;
    private int imgWidth;
    private int imgHeight;
    private double imgScaleX;
    private double imgScaleY;
    private volatile boolean imageDirty = true;
    private int normalWidth;
    private int normalHeight;

    private boolean draggingCompass;
    private boolean compassHovered;

    RotationOverlay(MapRotateController controller) {
        this.controller = controller;
        this.mapView = controller.getMapView();
        MapScaler foundScaleBar = null;
        for (java.awt.Component child : mapView.getComponents()) {
            if (child instanceof MapScaler) {
                foundScaleBar = (MapScaler) child;
                break;
            }
        }
        this.scaleBar = foundScaleBar;
        setOpaque(true);
        setFocusable(true);
        setDoubleBuffered(false);

        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (getWidth() > 0 && getHeight() > 0) {
                    controller.prepareVirtualSize(getWidth(), getHeight());
                    imageDirty = true;
                }
            }
        });

        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (isCompassHit(e.getPoint()) && e.getButton() == MouseEvent.BUTTON1) {
                    draggingCompass = true;
                    compassHovered = true;
                    controller.setAngleFromDrag(controller.getAngle());
                    repaint();
                    return;
                }
                requestFocusInWindow();
                forward(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (draggingCompass && e.getButton() == MouseEvent.BUTTON1) {
                    draggingCompass = false;
                    controller.endAngleDrag();
                    repaint();
                    return;
                }
                forward(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (isCompassHit(e.getPoint())) {
                    if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() >= 2) {
                        controller.setAngle(0);
                    }
                    return;
                }
                forward(e);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                boolean over = isCompassHit(e.getPoint());
                if (over != compassHovered) {
                    compassHovered = over;
                    repaint();
                }
                if (over) {
                    setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                } else {
                    syncCursor();
                    forward(e);
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (draggingCompass) {
                    Point2D.Double c = compassCenter();
                    double dx = e.getX() - c.x;
                    double dy = e.getY() - c.y;
                    if (dx * dx + dy * dy >= 9.0) {
                        controller.setAngleFromDrag((int) Math.round(RotationMath.bearingDegrees(dx, dy)));
                    }
                    return;
                }
                forward(e);
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                forward(e);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (compassHovered) {
                    compassHovered = false;
                    repaint();
                }
                if (!draggingCompass) {
                    forward(e);
                }
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                if (isCompassHit(e.getPoint())) {
                    controller.nudgeAngle(e.getWheelRotation() < 0 ? 5 : -5);
                    e.consume();
                    return;
                }
                forwardWheel(e);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
    }

    void setNormalSize(int width, int height) {
        this.normalWidth = width;
        this.normalHeight = height;
    }

    void onActivated() {
        mapView.addPropertyChangeListener("cursor", cursorListener);
        syncCursor();
        draggingCompass = false;
        compassHovered = false;
        imageDirty = true;
        if (getWidth() > 0 && getHeight() > 0) {
            controller.prepareVirtualSize(getWidth(), getHeight());
        }
    }

    void onDeactivated() {
        mapView.removePropertyChangeListener("cursor", cursorListener);
        draggingCompass = false;
        compassHovered = false;
    }

    void angleChanged() {
        imageDirty = true;
        repaint();
    }

    void compassVisibilityChanged() {
        if (!controller.isCompassVisible()) {
            compassHovered = false;
        }
        repaint();
    }

    void markMapDirty() {
        imageDirty = true;
        repaint();
    }

    private void syncCursor() {
        Cursor cursor = mapView.getCursor();
        if (cursor != null && !cursor.equals(getCursor())) {
            setCursor(cursor);
        }
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        if (isCompassHit(event.getPoint())) {
            return COMPASS_TOOLTIP;
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // Compass helpers
    // ---------------------------------------------------------------------

    private Rectangle compassRect() {
        int w = getWidth() > 0 ? getWidth() : normalWidth;
        int h = getHeight() > 0 ? getHeight() : normalHeight;
        return CompassPainter.rectFor(w, h);
    }

    private Point2D.Double compassCenter() {
        Rectangle r = compassRect();
        return new Point2D.Double(r.getCenterX(), r.getCenterY());
    }

    private boolean isCompassHit(Point p) {
        if (!controller.isCompassVisible()) {
            return false;
        }
        Rectangle r = compassRect();
        return r.contains(p) && CompassPainter.hit(p.x - r.x, p.y - r.y, CompassPainter.COMPONENT_SIZE);
    }

    // ---------------------------------------------------------------------
    // Painting
    // ---------------------------------------------------------------------

    @Override
    protected void paintComponent(Graphics g) {
        int width = getWidth();
        int height = getHeight();
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            if (width <= 0 || height <= 0) {
                return;
            }
            g2.setColor(PaintColors.getBackgroundColor());
            g2.fillRect(0, 0, width, height);
            ensureMapImage(g2);
            if (mapImage == null) {
                return;
            }

            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2.drawImage(mapImage, 0, 0, width, height, 0, 0, imgWidth, imgHeight, null);

            if (scaleBar != null) {
                Graphics2D sg = (Graphics2D) g2.create();
                try {
                    sg.translate(scaleBar.getX(), scaleBar.getY());
                    scaleBar.paint(sg);
                } finally {
                    sg.dispose();
                }
            }

            // Imagery attribution is viewport-fixed: draw it unrotated in the real corner.
            controller.paintRasterAttribution(g2, width, height);

            if (controller.isCompassVisible()) {
                Rectangle r = compassRect();
                CompassPainter.paint(g2, r.getCenterX(), r.getCenterY(), CompassPainter.RADIUS,
                        controller.getAngle(), compassHovered || draggingCompass);
            }
        } finally {
            g2.dispose();
        }
    }

    private void ensureMapImage(Graphics2D g2) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        AffineTransform transform = g2.getTransform();
        double scaleX = transform.getScaleX();
        double scaleY = transform.getScaleY();
        if (scaleX <= 0 || scaleY <= 0) {
            scaleX = 1.0;
            scaleY = 1.0;
        }
        int pixelW = Math.max(1, (int) Math.ceil(width * scaleX));
        int pixelH = Math.max(1, (int) Math.ceil(height * scaleY));
        boolean sizeChanged = pixelW != imgWidth || pixelH != imgHeight
                || Math.abs(scaleX - imgScaleX) > 1e-6 || Math.abs(scaleY - imgScaleY) > 1e-6;
        if (mapImage == null || sizeChanged) {
            mapImage = new BufferedImage(pixelW, pixelH, BufferedImage.TYPE_INT_ARGB);
            imgWidth = pixelW;
            imgHeight = pixelH;
            imgScaleX = scaleX;
            imgScaleY = scaleY;
            imageDirty = true;
        }
        if (!imageDirty) {
            return;
        }
        imageDirty = false;
        Graphics2D ig = mapImage.createGraphics();
        try {
            ig.setColor(PaintColors.getBackgroundColor());
            ig.fillRect(0, 0, pixelW, pixelH);
            ig.setTransform(new AffineTransform(scaleX, 0, 0, scaleY, 0, 0));
            ig.setClip(0, 0, width, height);
            controller.renderComposite(ig, width, height);
        } catch (Throwable t) {
            Logging.error("map-rotate: map rendering failed: " + t);
            Logging.error(t);
            ig.setTransform(new AffineTransform());
            ig.setComposite(AlphaComposite.Src);
            ig.setColor(PaintColors.getBackgroundColor());
            ig.fillRect(0, 0, pixelW, pixelH);
        } finally {
            ig.dispose();
        }
    }

    // ---------------------------------------------------------------------
    // Mouse forwarding
    // ---------------------------------------------------------------------

    /**
     * Maps a point of the rotated overlay to the unrotated virtual MapView viewport
     * (diag x diag square centered on the map center).
     */
    private Point toVirtualPoint(Point p) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return p;
        }
        double diag = MapRotateController.virtualSizeFor(width, height);
        double dx = p.x - width / 2.0;
        double dy = p.y - height / 2.0;
        double r = Math.toRadians(controller.getAngle());
        double c = Math.cos(r);
        double s = Math.sin(r);
        double ux = dx * c + dy * s;
        double uy = -dx * s + dy * c;
        return new Point((int) Math.round(diag / 2.0 + ux), (int) Math.round(diag / 2.0 + uy));
    }

    @SuppressWarnings("deprecation")
    private void forward(MouseEvent e) {
        Point overlayPoint = e.getPoint();
        Point u = toVirtualPoint(overlayPoint);
        MouseEvent forwarded = new MouseEvent(mapView, e.getID(), e.getWhen(), e.getModifiers(),
                u.x, u.y, e.getXOnScreen(), e.getYOnScreen(), e.getClickCount(), e.isPopupTrigger(),
                e.getButton());
        mapView.dispatchEvent(forwarded);
        if (e.isPopupTrigger()) {
            relocatePopupSoon(overlayPoint, u);
        }
    }

    @SuppressWarnings("deprecation")
    private void forwardWheel(MouseWheelEvent e) {
        Point u = toVirtualPoint(e.getPoint());
        MouseWheelEvent forwarded = new MouseWheelEvent(mapView, e.getID(), e.getWhen(), e.getModifiers(),
                u.x, u.y, e.getXOnScreen(), e.getYOnScreen(), e.getClickCount(), e.isPopupTrigger(),
                e.getScrollType(), e.getScrollAmount(), e.getWheelRotation());
        mapView.dispatchEvent(forwarded);
    }

    /**
     * JOSM opens context menus in MapView coordinates. Move a freshly opened popup from
     * the virtual map point to the real pointer position on the rotated overlay.
     */
    private void relocatePopupSoon(Point overlayPoint, Point virtualPoint) {
        int dx = overlayPoint.x - virtualPoint.x;
        int dy = overlayPoint.y - virtualPoint.y;
        if (dx == 0 && dy == 0) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                MenuElement[] path = MenuSelectionManager.defaultManager().getSelectedPath();
                if (path != null && path.length > 0 && path[0] instanceof JPopupMenu) {
                    JPopupMenu popup = (JPopupMenu) path[0];
                    if (popup.isShowing()) {
                        Point loc = popup.getLocation();
                        popup.setLocation(loc.x + dx, loc.y + dy);
                    }
                }
            } catch (RuntimeException ex) {
                Logging.debug("map-rotate: popup relocation skipped: " + ex);
            }
        });
    }
}
