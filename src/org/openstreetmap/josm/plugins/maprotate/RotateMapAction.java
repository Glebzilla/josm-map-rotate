package org.openstreetmap.josm.plugins.maprotate;

import java.awt.event.ActionEvent;

import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.tools.ImageProvider;

/** Menu action that opens the map rotation controls. */
public class RotateMapAction extends JosmAction {

    public RotateMapAction() {
        super();
        putValue(NAME, "Поворот карты…");
        putValue(SHORT_DESCRIPTION, "Повернуть карту (все слои) на удобный угол и показать компас");
        try {
            putValue(SMALL_ICON, ImageProvider.get("maprotate"));
        } catch (RuntimeException e) {
            // Icon is optional, the action works without it.
        }
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        MapRotateController controller = MapRotateController.getCurrent();
        if (controller != null) {
            controller.showDialog();
        }
    }
}
