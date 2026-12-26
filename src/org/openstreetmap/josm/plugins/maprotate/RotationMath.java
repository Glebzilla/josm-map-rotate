package org.openstreetmap.josm.plugins.maprotate;

import java.awt.geom.Point2D;

/**
 * Pure geometry helpers for rotating the map view.
 *
 * <p>Angles are in degrees, positive means clockwise rotation of the map on screen
 * (0 = north up, +90 = north to the right).</p>
 */
final class RotationMath {

    private RotationMath() {
    }

    /** Normalizes an angle to the range [-180, 180]. */
    static int normalizeAngle(int angle) {
        while (angle > 180) {
            angle -= 360;
        }
        while (angle < -180) {
            angle += 360;
        }
        return angle;
    }

    /**
     * Returns the direction of a pointer relative to the compass center.
     * 0 degrees is up, 90 degrees is right, -90 degrees is left.
     */
    static double bearingDegrees(double dx, double dy) {
        return Math.toDegrees(Math.atan2(dx, -dy));
    }

    /** Maps a map-view point (unrotated view coordinates) to the rotated overlay. */
    static Point2D.Double toOverlay(double x, double y, double cx, double cy, double angleDeg) {
        double r = Math.toRadians(angleDeg);
        double c = Math.cos(r);
        double s = Math.sin(r);
        double dx = x - cx;
        double dy = y - cy;
        return new Point2D.Double(cx + dx * c - dy * s, cy + dx * s + dy * c);
    }

    /** Maps an overlay point back to the unrotated map-view coordinates. */
    static Point2D.Double toMap(double x, double y, double cx, double cy, double angleDeg) {
        double r = Math.toRadians(angleDeg);
        double c = Math.cos(r);
        double s = Math.sin(r);
        double dx = x - cx;
        double dy = y - cy;
        return new Point2D.Double(cx + dx * c + dy * s, cy - dx * s + dy * c);
    }

    /** Rounds a point to integer component coordinates. */
    static java.awt.Point round(Point2D p) {
        return new java.awt.Point((int) Math.round(p.getX()), (int) Math.round(p.getY()));
    }
}
