package org.openstreetmap.josm.plugins.maprotate;

import java.util.Collections;
import java.util.Map;
import java.util.function.Consumer;

import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.ProjectionBounds;
import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.coor.ILatLon;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.projection.Projecting;
import org.openstreetmap.josm.data.projection.Projection;

/**
 * A projection wrapper whose east/north coordinates are rotated clockwise by a fixed
 * angle on screen.
 *
 * <p>It is only installed into the hidden MapView's state while the map is rotated.
 * Vector layers (OSM data, GPX, markers, notes, ...) are rendered natively with this
 * projection: geometry, hit testing and label placement work in rotated screen space,
 * so ordinary labels stay horizontal and labels placed along lines follow the lines.</p>
 *
 * <p>Raster imagery layers cannot use this projection (their tile drawing assumes
 * north-up EastNorth axes); the plugin paints those layers separately with a rotated
 * Graphics2D transform.</p>
 */
final class RotatedProjection implements Projection {

    private final Projection base;
    private final double angleDegrees;
    private final double cos;
    private final double sin;
    private final ProjectionBounds worldBoundsBoxEastNorth;

    RotatedProjection(Projection base, double angleDegrees) {
        this.base = base;
        this.angleDegrees = angleDegrees;
        double radians = Math.toRadians(angleDegrees);
        this.cos = Math.cos(radians);
        this.sin = Math.sin(radians);
        this.worldBoundsBoxEastNorth = rotateBounds(base.getWorldBoundsBoxEastNorth());
    }

    Projection getRotatedBase() {
        return base;
    }

    double getAngleDegrees() {
        return angleDegrees;
    }

    /** Rotates a real (base projection) east/north point into rotated screen-aligned coordinates. */
    EastNorth rotate(EastNorth en) {
        double e = en.east();
        double n = en.north();
        return new EastNorth(e * cos + n * sin, -e * sin + n * cos);
    }

    /** Inverse of {@link #rotate(EastNorth)}. */
    EastNorth unrotate(EastNorth en) {
        double e = en.east();
        double n = en.north();
        return new EastNorth(e * cos - n * sin, e * sin + n * cos);
    }

    private ProjectionBounds rotateBounds(ProjectionBounds box) {
        if (box == null) {
            return null;
        }
        double minE = box.minEast;
        double maxE = box.maxEast;
        double minN = box.minNorth;
        double maxN = box.maxNorth;
        ProjectionBounds result = new ProjectionBounds(rotate(new EastNorth(minE, minN)));
        result.extend(rotate(new EastNorth(minE, maxN)));
        result.extend(rotate(new EastNorth(maxE, minN)));
        result.extend(rotate(new EastNorth(maxE, maxN)));
        return result;
    }

    private ProjectionBounds unrotateBounds(ProjectionBounds box) {
        if (box == null) {
            return null;
        }
        double minE = box.minEast;
        double maxE = box.maxEast;
        double minN = box.minNorth;
        double maxN = box.maxNorth;
        ProjectionBounds result = new ProjectionBounds(unrotate(new EastNorth(minE, minN)));
        result.extend(unrotate(new EastNorth(minE, maxN)));
        result.extend(unrotate(new EastNorth(maxE, minN)));
        result.extend(unrotate(new EastNorth(maxE, maxN)));
        return result;
    }

    @Override
    public EastNorth latlon2eastNorth(ILatLon ll) {
        return rotate(base.latlon2eastNorth(ll));
    }

    @Override
    public LatLon eastNorth2latlon(EastNorth en) {
        return base.eastNorth2latlon(unrotate(en));
    }

    @Override
    public LatLon eastNorth2latlonClamped(EastNorth en) {
        return base.eastNorth2latlonClamped(unrotate(en));
    }

    /**
     * Returns this wrapper, not the unrotated base: MapViewState uses
     * getBaseProjection() as the active projection for converting coordinates.
     */
    @Override
    public Projection getBaseProjection() {
        return this;
    }

    @Override
    public Map<ProjectionBounds, Projecting> getProjectingsForArea(ProjectionBounds area) {
        return Collections.singletonMap(area, this);
    }

    @Override
    public double getDefaultZoomInPPD() {
        return base.getDefaultZoomInPPD();
    }

    @Override
    public String toCode() {
        return base.toCode();
    }

    @Override
    public Bounds getWorldBoundsLatLon() {
        return base.getWorldBoundsLatLon();
    }

    @Override
    public ProjectionBounds getWorldBoundsBoxEastNorth() {
        return new ProjectionBounds(worldBoundsBoxEastNorth.minEast, worldBoundsBoxEastNorth.minNorth,
                worldBoundsBoxEastNorth.maxEast, worldBoundsBoxEastNorth.maxNorth);
    }

    @Override
    public Bounds getLatLonBoundsBox(ProjectionBounds pb) {
        return base.getLatLonBoundsBox(unrotateBounds(pb));
    }

    @Override
    public ProjectionBounds getEastNorthBoundsBox(ProjectionBounds box, Projection boxProjection) {
        if (boxProjection == this) {
            return new ProjectionBounds(box.minEast, box.minNorth, box.maxEast, box.maxNorth);
        }
        ProjectionBounds baseBox;
        if (boxProjection instanceof RotatedProjection) {
            RotatedProjection other = (RotatedProjection) boxProjection;
            ProjectionBounds unrotated = other.unrotateBounds(box);
            baseBox = other.base.equals(this.base) ? unrotated : base.getEastNorthBoundsBox(unrotated, other.base);
        } else {
            baseBox = base.getEastNorthBoundsBox(box, boxProjection);
        }
        return rotateBounds(baseBox);
    }

    @Override
    public double getMetersPerUnit() {
        return base.getMetersPerUnit();
    }

    @Override
    public boolean switchXY() {
        return base.switchXY();
    }

    @Override
    public void visitOutline(Bounds bounds, Consumer<EastNorth> visitor) {
        base.visitOutline(bounds, en -> visitor.accept(rotate(en)));
    }

    @Override
    public String toString() {
        return base + " rotated " + angleDegrees + "°";
    }
}
