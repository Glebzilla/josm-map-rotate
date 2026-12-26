package org.openstreetmap.josm.plugins.maprotate;

import java.awt.AWTEvent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import javax.swing.JComponent;
import javax.swing.RepaintManager;
import javax.swing.SwingUtilities;

import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.osm.visitor.paint.PaintColors;
import org.openstreetmap.josm.data.preferences.BooleanProperty;
import org.openstreetmap.josm.data.projection.Projection;
import org.openstreetmap.josm.gui.MapFrame;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.gui.MapViewState;
import org.openstreetmap.josm.gui.NavigatableComponent;
import org.openstreetmap.josm.gui.layer.AbstractOsmDataLayer;
import org.openstreetmap.josm.gui.layer.ImageryLayer;
import org.openstreetmap.josm.gui.layer.Layer;
import org.openstreetmap.josm.gui.layer.MapViewPaintable;
import org.openstreetmap.josm.tools.Logging;

/**
 * Owns the rotation state of one MapFrame.
 *
 * <p>At 0 degrees the MapView is completely native and only a small compass
 * component sits in its top-right corner. For any non-zero angle a full-size
 * {@link RotationOverlay} covers the map and the hidden MapView receives forwarded
 * mouse events.</p>
 *
 * <p>While rotated, the hidden MapView keeps a normal (unrotated) state in a larger
 * virtual viewport that covers the rotated viewport. Mouse events are mapped from the
 * overlay into that virtual viewport, so hit testing, selection, dragging, zooming and
 * panning work in the same coordinate system as usual.</p>
 *
 * <p>Rendering is done per layer into the overlay image:</p>
 * <ul>
 *   <li>OSM data layers are painted with a {@link RotatedProjection} state: geometry
 *       and label placement happen directly in rotated screen coordinates. Ordinary
 *       labels are therefore horizontal, while labels placed along ways (street names)
 *       follow the rotated ways.</li>
 *   <li>Raster imagery layers are painted in the virtual unrotated viewport and then
 *       transformed with a rotated Graphics2D: tiles, including text baked into them,
 *       rotate as a bitmap.</li>
 *   <li>Legacy layers (GPX, markers, notes, plugins) are painted through the same
 *       rotated Graphics2D, but with {@link HorizontalTextGraphics2D} so their labels
 *       stay horizontal.</li>
 *   <li>Temporary layers (selection rectangle, grid) and the map play head are
 *       transformed the same way, with horizontal text.</li>
 * </ul>
 */
public final class MapRotateController {

    /** Whether to show the small compass on the map. */
    public static final BooleanProperty PROP_COMPASS_VISIBLE =
            new BooleanProperty("maprotate.compass.visible", true);

    private static final Field STATE_FIELD;
    private static final Constructor<MapViewState> STATE_CTOR;

    static {
        try {
            STATE_FIELD = NavigatableComponent.class.getDeclaredField("state");
            STATE_FIELD.setAccessible(true);
            STATE_CTOR = MapViewState.class.getDeclaredConstructor(
                    org.openstreetmap.josm.data.projection.Projecting.class,
                    int.class, int.class, double.class, EastNorth.class);
            STATE_CTOR.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static MapRotateController current;

    private final MapFrame frame;
    private final MapView mapView;
    private final Container parent;
    private final GridBagConstraints overlayConstraints;
    private final CompassComponent compass;
    private final RotationOverlay overlay;
    private final List<Consumer<Integer>> angleListeners = new CopyOnWriteArrayList<>();
    private final Map<Component, Boolean> hiddenChildren = new IdentityHashMap<>();

    private RotateMapDialog dialog;
    private RepaintManager defaultRepaintManager;
    private RotatingRepaintManager rotatingRepaintManager;
    private boolean rotationMode;
    private boolean compassVisible;
    private boolean angleDragging;
    private int angle;
    private int virtualSize;

    // Compass drag that starts on the native compass child and continues after the overlay appears.
    private AWTEventListener compassDragListener;
    private Point compassDragCenterScreen;
    private boolean compassDragMoved;

    private MapRotateController(MapFrame frame) {
        this.frame = frame;
        this.mapView = frame.mapView;
        Component p = mapView.getParent();
        if (!(p instanceof Container)) {
            throw new IllegalStateException("MapView has no parent container");
        }
        this.parent = (Container) p;
        GridBagConstraints gbc = new GridBagConstraints();
        if (parent.getLayout() instanceof GridBagLayout) {
            GridBagConstraints existing = ((GridBagLayout) parent.getLayout()).getConstraints(mapView);
            if (existing != null) {
                gbc = (GridBagConstraints) existing.clone();
            }
        }
        this.overlayConstraints = gbc;
        this.overlay = new RotationOverlay(this);
        this.overlay.setVisible(false);
        this.compass = new CompassComponent(this);
        this.compassVisible = Boolean.TRUE.equals(PROP_COMPASS_VISIBLE.get());
        this.angle = 0;
    }

    /** Attaches the plugin to a freshly created map frame. */
    static void attach(MapFrame frame) {
        if (frame == null || frame.mapView == null) {
            return;
        }
        if (current != null && current.frame == frame) {
            return;
        }
        if (current != null) {
            current.detach();
        }
        try {
            MapRotateController controller = new MapRotateController(frame);
            current = controller;
            controller.install();
        } catch (Throwable t) {
            Logging.error("map-rotate: cannot attach to MapFrame: " + t);
            Logging.error(t);
        }
    }

    /** Detaches from the given map frame (or whatever is attached). */
    static void detach(MapFrame frame) {
        MapRotateController c = current;
        if (c == null || (frame != null && c.frame != frame)) {
            return;
        }
        c.detach();
        current = null;
    }

    static MapRotateController getCurrent() {
        MapFrame map = org.openstreetmap.josm.gui.MainApplication.getMap();
        if (current == null || current.frame != map) {
            if (map != null) {
                attach(map);
            }
        }
        return current;
    }

    private void install() {
        mapView.add(compass);
        repositionCompass();
        mapView.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                repositionCompass();
            }
        });
        compass.setVisible(compassVisible && !rotationMode);
        Logging.info("map-rotate: attached");
    }

    private void detach() {
        setAngleInternal(0, false, false);
        try {
            if (dialog != null) {
                dialog.dispose();
                dialog = null;
            }
        } catch (Throwable t) {
            Logging.warn("map-rotate: dialog dispose failed: " + t);
        }
        removeCompassDragListener();
        compass.setVisible(false);
        try {
            mapView.remove(compass);
        } catch (Throwable t) {
            Logging.warn("map-rotate: remove compass failed: " + t);
        }
    }

    public int getAngle() {
        return angle;
    }

    /** True while the compass is being dragged. */
    boolean isAngleDragging() {
        return angleDragging;
    }

    /** True while the rotated overlay is active. */
    public boolean isRotationMode() {
        return rotationMode;
    }

    public boolean isCompassVisible() {
        return compassVisible;
    }

    MapView getMapView() {
        return mapView;
    }

    MapFrame getFrame() {
        return frame;
    }

    RotationOverlay getOverlay() {
        return overlay;
    }

    /** Size of the hidden virtual (unrotated) MapView viewport. */
    int getVirtualSize() {
        return virtualSize;
    }

    /** Side of the unrotated square needed to cover a viewport of the given size at any angle. */
    static int virtualSizeFor(int width, int height) {
        return (int) Math.ceil(Math.hypot(width, height)) + 4;
    }

    public void addAngleListener(Consumer<Integer> listener) {
        angleListeners.add(listener);
    }

    public void removeAngleListener(Consumer<Integer> listener) {
        angleListeners.remove(listener);
    }

    private void fireAngleChanged() {
        for (Consumer<Integer> l : angleListeners) {
            try {
                l.accept(angle);
            } catch (RuntimeException e) {
                Logging.warn("map-rotate: angle listener failed: " + e);
            }
        }
    }

    /** Shows (or brings to front) the control dialog. */
    public void showDialog() {
        if (dialog == null) {
            Window owner = frame.getTopLevelAncestor() instanceof Window
                    ? (Window) frame.getTopLevelAncestor()
                    : org.openstreetmap.josm.gui.MainApplication.getMainFrame();
            dialog = new RotateMapDialog(owner, this);
        }
        dialog.setVisible(true);
        dialog.toFront();
        dialog.requestFocus();
    }

    /** Sets an absolute angle in degrees, clockwise. */
    public void setAngle(int newAngle) {
        setAngleInternal(newAngle, false, true);
    }

    /** Called by the overlay while dragging the compass. */
    void setAngleFromDrag(int newAngle) {
        setAngleInternal(newAngle, true, true);
    }

    /** Called when the pointer is released after dragging the compass. */
    void endAngleDrag() {
        if (!angleDragging) {
            return;
        }
        angleDragging = false;
        if (angle == 0 && rotationMode) {
            leaveRotationMode();
        } else if (rotationMode) {
            overlay.repaint();
        }
    }

    void nudgeAngle(int delta) {
        setAngle(RotationMath.normalizeAngle(angle + delta));
    }

    private void setAngleInternal(int newAngle, boolean dragging, boolean notify) {
        int a = RotationMath.normalizeAngle(newAngle);
        boolean changed = a != angle || dragging != angleDragging;
        angle = a;
        angleDragging = dragging;
        if (a != 0 || dragging) {
            if (!rotationMode) {
                enterRotationMode();
            }
            if (rotationMode) {
                overlay.angleChanged();
            }
        } else if (rotationMode) {
            leaveRotationMode();
        } else {
            compass.repaint();
        }
        if (changed && notify) {
            fireAngleChanged();
        }
    }

    public void setCompassVisible(boolean visible) {
        if (compassVisible == visible) {
            return;
        }
        compassVisible = visible;
        try {
            PROP_COMPASS_VISIBLE.put(visible);
        } catch (RuntimeException e) {
            Logging.warn("map-rotate: could not save compass preference: " + e);
        }
        if (rotationMode) {
            overlay.compassVisibilityChanged();
        } else {
            compass.setVisible(visible);
            repositionCompass();
        }
    }

    private void repositionCompass() {
        if (rotationMode) {
            return;
        }
        compass.setBounds(CompassPainter.rectFor(mapView.getWidth(), mapView.getHeight()));
    }

    // ---------------------------------------------------------------------
    // Rotation mode (overlay active)
    // ---------------------------------------------------------------------

    private void enterRotationMode() {
        if (rotationMode) {
            return;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::enterRotationMode);
            return;
        }
        if (mapView.getParent() != parent) {
            return;
        }
        Rectangle bounds = mapView.getBounds();
        if (bounds.width <= 0 || bounds.height <= 0) {
            return;
        }

        rotationMode = true;
        int diag = virtualSizeFor(bounds.width, bounds.height);
        virtualSize = diag;
        MapViewState nativeState = mapView.getState();
        EastNorth center = nativeState.getCenter().getEastNorth();
        double scale = nativeState.getScale();
        Projection base = nativeState.getProjection();
        setState(buildState(base, diag, diag, scale, center));
        mapView.setSize(diag, diag);

        hiddenChildren.clear();
        for (Component c : mapView.getComponents()) {
            hiddenChildren.put(c, c.isVisible());
            c.setVisible(false);
        }
        mapView.setVisible(false);
        overlay.setNormalSize(bounds.width, bounds.height);

        if (overlay.getParent() != parent) {
            parent.add(overlay, overlayConstraints);
        }
        overlay.setVisible(true);
        overlay.setBounds(bounds);
        parent.doLayout();

        if (defaultRepaintManager == null) {
            defaultRepaintManager = RepaintManager.currentManager(mapView);
        }
        if (rotatingRepaintManager == null) {
            rotatingRepaintManager = new RotatingRepaintManager(this);
        }
        try {
            RepaintManager rm = RepaintManager.currentManager(mapView);
            if (rm != rotatingRepaintManager) {
                rm.paintDirtyRegions();
            }
        } catch (RuntimeException e) {
            Logging.warn("map-rotate: could not flush repaint manager: " + e);
        }
        RepaintManager.setCurrentManager(rotatingRepaintManager);

        overlay.onActivated();
        parent.revalidate();
        overlay.repaint();
        overlay.requestFocusInWindow();
        Logging.info("map-rotate: rotation mode on");
    }

    private void leaveRotationMode() {
        if (!rotationMode) {
            return;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::leaveRotationMode);
            return;
        }

        MapViewState currentState = mapView.getState();
        int width = Math.max(1, overlay.getWidth() > 0 ? overlay.getWidth() : (int) Math.round(currentState.getViewWidth()));
        int height = Math.max(1, overlay.getHeight() > 0 ? overlay.getHeight() : (int) Math.round(currentState.getViewHeight()));
        MapViewState nativeState = buildState(currentState.getProjection(), width, height,
                currentState.getScale(), currentState.getCenter().getEastNorth());
        setState(nativeState);
        mapView.setSize(width, height);

        rotationMode = false;
        angleDragging = false;

        overlay.onDeactivated();
        try {
            if (rotatingRepaintManager != null) {
                rotatingRepaintManager.paintDirtyRegions();
            }
        } catch (RuntimeException e) {
            Logging.warn("map-rotate: could not flush rotating repaint manager: " + e);
        }
        if (defaultRepaintManager != null) {
            RepaintManager.setCurrentManager(defaultRepaintManager);
        }
        if (overlay.getParent() == parent) {
            parent.remove(overlay);
        }
        overlay.setVisible(false);

        for (Map.Entry<Component, Boolean> entry : hiddenChildren.entrySet()) {
            Component c = entry.getKey();
            if (c == compass) {
                c.setVisible(compassVisible);
            } else {
                c.setVisible(Boolean.TRUE.equals(entry.getValue()));
            }
        }
        hiddenChildren.clear();

        mapView.setVisible(true);
        mapView.setSize(width, height);
        parent.doLayout();
        mapView.revalidate();
        repositionCompass();
        mapView.repaint();
        Logging.info("map-rotate: rotation mode off");
        SwingUtilities.invokeLater(() -> {
            if (!rotationMode && mapView.isShowing()) {
                mapView.requestFocusInWindow();
            }
        });
    }

    /**
     * Called when the overlay size changes. Keeps the hidden virtual MapView large
     * enough to cover the whole rotated viewport at the same map center and scale.
     */
    void prepareVirtualSize(int width, int height) {
        if (!rotationMode || width <= 0 || height <= 0) {
            return;
        }
        int diag = virtualSizeFor(width, height);
        virtualSize = diag;
        overlay.setNormalSize(width, height);
        MapViewState st = mapView.getState();
        if ((int) Math.round(st.getViewWidth()) != diag || (int) Math.round(st.getViewHeight()) != diag
                || mapView.getWidth() != diag || mapView.getHeight() != diag) {
            setState(buildState(st.getProjection(), diag, diag, st.getScale(), st.getCenter().getEastNorth()));
            mapView.setSize(diag, diag);
        }
    }

    /** Called by the repaint manager whenever the hidden MapView wants to repaint. */
    void mapViewNeedsRepaint() {
        overlay.markMapDirty();
    }

    // ---------------------------------------------------------------------
    // Rendering (called by RotationOverlay into its image)
    // ---------------------------------------------------------------------

    /**
     * Renders all visible layers and temporary layers into the overlay image.
     * The graphics context uses logical overlay coordinates and a HiDPI scale transform.
     */
    void renderComposite(Graphics2D g, int width, int height) {
        prepareVirtualSize(width, height);
        mapView.prepareToDraw();
        prepareVirtualSize(width, height);

        MapViewState virtualState = mapView.getState();
        int diag = (int) Math.round(virtualState.getViewWidth());
        EastNorth center = virtualState.getCenter().getEastNorth();
        double scale = virtualState.getScale();
        Projection base = virtualState.getProjection();

        g.setColor(PaintColors.getBackgroundColor());
        g.fillRect(0, 0, width, height);

        for (Layer layer : mapView.getLayerManager().getVisibleLayersInZOrder()) {
            try {
                if (layer instanceof AbstractOsmDataLayer) {
                    paintOsmLayer(layer, g, width, height, base, scale, center, virtualState, diag);
                } else if (layer instanceof ImageryLayer) {
                    paintTransformedLayer(layer, g, width, height, diag, false);
                } else {
                    paintTransformedLayer(layer, g, width, height, diag, true);
                }
            } catch (RuntimeException e) {
                Logging.warn("map-rotate: painting layer " + layer.getName() + " failed: " + e);
                Logging.warn(e);
            }
        }

        paintTemporaryAndOverlayLayers(g, width, height, diag);
        drawFilterOsd(g);
    }

    /**
     * OSM data layers are painted with a rotated projection state directly into the
     * overlay buffer. JOSM's own label engine then keeps ordinary labels horizontal and
     * places labels along ways onto the rotated ways.
     */
    private void paintOsmLayer(Layer layer, Graphics2D g, int width, int height, Projection base,
                               double scale, EastNorth baseCenter, MapViewState virtualState, int diag) {
        RotatedProjection wrapper = new RotatedProjection(base, angle);
        EastNorth rotatedCenter = wrapper.rotate(baseCenter);
        MapViewState rotatedState = buildState(wrapper, width, height, scale, rotatedCenter);
        try {
            setState(rotatedState);
            mapView.setSize(width, height);
            mapView.paintLayer(layer, g);
        } finally {
            setState(virtualState);
            mapView.setSize(diag, diag);
        }
    }

    /**
     * Paints a layer that works in the virtual unrotated viewport: the Graphics2D is
     * rotated around the map center. Raster imagery rotates as-is (including baked text);
     * legacy vector layers get {@link HorizontalTextGraphics2D} so their text stays
     * horizontal.
     */
    private void paintTransformedLayer(Layer layer, Graphics2D g, int width, int height, int diag,
                                       boolean horizontalText) {
        Graphics2D rg = createRotatedGraphics(g, width, height, diag);
        try {
            if (horizontalText) {
                double sx = g.getTransform().getScaleX();
                double sy = g.getTransform().getScaleY();
                Graphics2D hg = new HorizontalTextGraphics2D(rg, sx, sy);
                try {
                    mapView.paintLayer(layer, hg);
                } finally {
                    hg.dispose();
                }
            } else {
                mapView.paintLayer(layer, rg);
            }
        } finally {
            if (!horizontalText) {
                rg.dispose();
            }
        }
    }

    /**
     * Creates a Graphics2D view of the overlay buffer that accepts coordinates of the
     * unrotated virtual viewport (diag x diag, centered on the map center) and maps them
     * rotated onto the overlay.
     */
    private Graphics2D createRotatedGraphics(Graphics2D g, int width, int height, int diag) {
        Graphics2D rg = (Graphics2D) g.create();
        AffineTransform at = rg.getTransform();
        at.translate(width / 2.0, height / 2.0);
        at.rotate(Math.toRadians(angle));
        at.translate(-diag / 2.0, -diag / 2.0);
        rg.setTransform(at);
        rg.setClip(0, 0, diag, diag);
        return rg;
    }

    private void paintTemporaryAndOverlayLayers(Graphics2D g, int width, int height, int diag) {
        Bounds box;
        try {
            box = mapView.getLatLonBounds(new Rectangle(0, 0, diag, diag));
        } catch (RuntimeException e) {
            box = null;
        }
        double sx = g.getTransform().getScaleX();
        double sy = g.getTransform().getScaleY();

        // Temporary layers (selection rectangle, grid, ...) and the play head live in the
        // virtual viewport coordinate system, so draw them through the rotated transform.
        Graphics2D rg = createRotatedGraphics(g, width, height, diag);
        try {
            Graphics2D hg = new HorizontalTextGraphics2D(rg, sx, sy);
            try {
                for (MapViewPaintable mvp : mapView.getTemporaryLayers()) {
                    try {
                        mvp.paint(hg, mapView, box);
                    } catch (RuntimeException e) {
                        Logging.warn("map-rotate: temporary layer painting failed: " + e);
                    }
                }
                if (mapView.playHeadMarker != null) {
                    try {
                        mapView.playHeadMarker.paint(hg, mapView);
                    } catch (RuntimeException e) {
                        Logging.debug("map-rotate: play head painting skipped: " + e);
                    }
                }
            } finally {
                hg.dispose();
            }
        } finally {
            // hg.dispose() already disposed rg (it delegates dispose()).
        }

        // World borders are drawn in virtual coordinates, rotated with the map.
        Graphics2D wg = createRotatedGraphics(g, width, height, diag);
        try {
            Color oldColor = wg.getColor();
            java.awt.Stroke oldStroke = wg.getStroke();
            wg.setColor(Color.WHITE);
            wg.setStroke(new BasicStroke(1.0f));
            Bounds world = mapView.getState().getProjection().getWorldBoundsLatLon();
            Area border = mapView.getState().getArea(world);
            wg.draw(border);
            wg.setColor(oldColor);
            wg.setStroke(oldStroke);
        } catch (RuntimeException e) {
            Logging.debug("map-rotate: world border painting skipped: " + e);
        } finally {
            wg.dispose();
        }
    }

    /** Draws imagery attribution at the real bottom-right corner, unrotated. */
    void paintRasterAttribution(Graphics2D g, int width, int height) {
        MapViewState virtualState = mapView.getState();
        int diag = (int) Math.round(virtualState.getViewWidth());
        MapViewState normalState = buildState(virtualState.getProjection(), width, height,
                virtualState.getScale(), virtualState.getCenter().getEastNorth());
        try {
            setState(normalState);
            mapView.setSize(width, height);
            for (Layer layer : mapView.getLayerManager().getVisibleLayersInZOrder()) {
                paintAttributionCompat(layer, g);
            }
        } catch (RuntimeException e) {
            Logging.debug("map-rotate: attribution painting skipped: " + e);
        } finally {
            setState(virtualState);
            mapView.setSize(diag, diag);
        }
    }

    /**
     * Calls the tile layer's viewport-fixed attribution painter when the running JOSM
     * version provides it (newer versions). Older versions simply skip this step.
     */
    private void paintAttributionCompat(Layer layer, Graphics2D g) {
        try {
            java.lang.reflect.Method method = layer.getClass().getMethod("paintAttribution", Graphics2D.class, MapView.class);
            method.invoke(layer, g, mapView);
        } catch (NoSuchMethodException e) {
            // Not an imagery attribution layer or an older JOSM without this hook.
        } catch (ReflectiveOperationException | RuntimeException e) {
            Logging.debug("map-rotate: attribution painting skipped: " + e);
        }
    }

    /**
     * Draws the OSM filter OSD text when the running JOSM version supports it. Called
     * reflectively because AutoFilterManager's API differs between JOSM versions.
     */
    private void drawFilterOsd(Graphics2D g) {
        try {
            Class<?> clazz = Class.forName("org.openstreetmap.josm.gui.autofilter.AutoFilterManager");
            Object manager = clazz.getMethod("getInstance").invoke(null);
            Object combined;
            try {
                combined = clazz.getMethod("getCurrentCombinedFilter").invoke(manager);
            } catch (NoSuchMethodException e) {
                return; // older JOSM without combined auto-filter
            }
            if (combined != null) {
                clazz.getMethod("drawOSDText", Graphics2D.class).invoke(manager, g);
                return;
            }
            MapFrame map = org.openstreetmap.josm.gui.MainApplication.getMap();
            if (map != null && map.filterDialog != null
                    && org.openstreetmap.josm.gui.MainApplication.isDisplayingMapView()) {
                map.filterDialog.drawOSDText(g);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Logging.debug("map-rotate: filter OSD painting skipped: " + e);
        }
    }

    // ---------------------------------------------------------------------
    // State construction helpers
    // ---------------------------------------------------------------------

    private MapViewState buildState(org.openstreetmap.josm.data.projection.Projecting projecting,
                                    int width, int height, double scale, EastNorth centerEN) {
        EastNorth topLeft = new EastNorth(
                centerEN.east() - width / 2.0 * scale,
                centerEN.north() + height / 2.0 * scale);
        try {
            return STATE_CTOR.newInstance(projecting, width, height, scale, topLeft);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create MapViewState", e);
        }
    }

    private void setState(MapViewState state) {
        try {
            STATE_FIELD.set(mapView, state);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot update MapView state", e);
        }
    }

    // ---------------------------------------------------------------------
    // Compass dragging when it starts in native (north-up) mode
    // ---------------------------------------------------------------------

    void beginCompassDragFromChild(CompassComponent source) {
        removeCompassDragListener();
        try {
            Point loc = source.getLocationOnScreen();
            compassDragCenterScreen = new Point(loc.x + source.getWidth() / 2, loc.y + source.getHeight() / 2);
        } catch (RuntimeException e) {
            return;
        }
        compassDragMoved = false;
        compassDragListener = event -> {
            if (!(event instanceof MouseEvent)) {
                return;
            }
            MouseEvent me = (MouseEvent) event;
            if (me.getID() == MouseEvent.MOUSE_DRAGGED) {
                double dx = me.getXOnScreen() - compassDragCenterScreen.x;
                double dy = me.getYOnScreen() - compassDragCenterScreen.y;
                if (!compassDragMoved && dx * dx + dy * dy < 25.0) {
                    return;
                }
                compassDragMoved = true;
                int a = (int) Math.round(RotationMath.bearingDegrees(dx, dy));
                setAngleFromDrag(a);
            } else if (me.getID() == MouseEvent.MOUSE_RELEASED && me.getButton() == MouseEvent.BUTTON1) {
                removeCompassDragListener();
                compassDragMoved = false;
                endAngleDrag();
            }
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(compassDragListener,
                AWTEvent.MOUSE_MOTION_EVENT_MASK | AWTEvent.MOUSE_EVENT_MASK);
    }

    private void removeCompassDragListener() {
        if (compassDragListener != null) {
            try {
                Toolkit.getDefaultToolkit().removeAWTEventListener(compassDragListener);
            } catch (RuntimeException e) {
                Logging.warn("map-rotate: could not remove compass drag listener: " + e);
            }
            compassDragListener = null;
        }
    }

    // ---------------------------------------------------------------------
    // Repaint manager redirect
    // ---------------------------------------------------------------------

    private static final class RotatingRepaintManager extends RepaintManager {
        private final MapRotateController controller;

        RotatingRepaintManager(MapRotateController controller) {
            this.controller = controller;
        }

        @Override
        public void addDirtyRegion(JComponent c, int x, int y, int w, int h) {
            if (c == controller.mapView && controller.rotationMode) {
                controller.mapViewNeedsRepaint();
                return;
            }
            super.addDirtyRegion(c, x, y, w, h);
        }
    }
}
