package org.openstreetmap.josm.plugins.maprotate;

import javax.swing.SwingUtilities;

import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.MainMenu;
import org.openstreetmap.josm.gui.MapFrame;
import org.openstreetmap.josm.plugins.Plugin;
import org.openstreetmap.josm.plugins.PluginInformation;
import org.openstreetmap.josm.tools.Logging;

/**
 * Small JOSM plugin to rotate the whole map view (all layers) and show a compass.
 */
public class MapRotatePlugin extends Plugin {

    private RotateMapAction action;
    private boolean actionInstalled;

    public MapRotatePlugin(PluginInformation info) {
        super(info);
        MainApplication.addAndFireMapFrameListener(this);
    }

    @Override
    public void mapFrameInitialized(MapFrame oldFrame, MapFrame newFrame) {
        if (oldFrame != null) {
            MapRotateController.detach(oldFrame);
        }
        if (newFrame != null) {
            MapRotateController.attach(newFrame);
            installAction();
        }
    }

    private void installAction() {
        if (actionInstalled) {
            return;
        }
        if (SwingUtilities.isEventDispatchThread()) {
            installActionOnEdt();
        } else {
            SwingUtilities.invokeLater(this::installActionOnEdt);
        }
    }

    private void installActionOnEdt() {
        if (actionInstalled) {
            return;
        }
        try {
            if (MainApplication.getMenu() == null) {
                SwingUtilities.invokeLater(this::installActionOnEdt);
                return;
            }
            action = new RotateMapAction();
            MainMenu.add(MainApplication.getMenu().viewMenu, action);
            actionInstalled = true;
            Logging.info("map-rotate: menu action installed");
        } catch (Throwable t) {
            Logging.error("map-rotate: cannot install menu action: " + t);
            Logging.error(t);
        }
    }
}
