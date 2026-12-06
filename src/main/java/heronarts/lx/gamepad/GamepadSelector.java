/**
 * Copyright 2026- Justin K. Belcher, Heron Arts LLC
 *
 * This file is part of the LX Studio software library. By using
 * LX, you agree to the terms of the LX Studio Software License
 * and Distribution Agreement, available at: http://lx.studio/license
 *
 * Please note that the LX license is not open-source. The license
 * allows for free, non-commercial use.
 *
 * HERON ARTS MAKES NO WARRANTY, EXPRESS, IMPLIED, STATUTORY, OR
 * OTHERWISE, AND SPECIFICALLY DISCLAIMS ANY WARRANTY OF
 * MERCHANTABILITY, NON-INFRINGEMENT, OR FITNESS FOR A PARTICULAR
 * PURPOSE, WITH RESPECT TO THE SOFTWARE.
 *
 * @author Justin K. Belcher <justin@jkb.studio>
 */

package heronarts.lx.gamepad;

import heronarts.lx.LX;
import heronarts.lx.LXComponent;
import heronarts.lx.parameter.DiscreteParameter;

/**
 * Parameter that chooses which gamepad a component reads: all the connected
 * gamepads merged into one, which is the default, or the gamepad of one slot.
 */
public class GamepadSelector extends DiscreteParameter {

  /**
   * Value that selects all the connected gamepads merged into one. The values
   * above it select a slot, starting from 1.
   */
  public static final int ANY = 0;

  private static final String[] OPTIONS = new String[1 + LXGamepadEngine.NUM_GAMEPADS];
  static {
    OPTIONS[ANY] = "Any";
    for (int i = 1; i < OPTIONS.length; ++i) {
      OPTIONS[i] = String.valueOf(i);
    }
  }

  public GamepadSelector(String label) {
    super(label, OPTIONS);
    setDescription("Which gamepad to use");
  }

  @Override
  public GamepadSelector setDescription(String description) {
    super.setDescription(description);
    return this;
  }

  /**
   * Gets the selected gamepad. The selector must have been added to a component.
   *
   * @return Gamepad, never null
   */
  public Gamepad getGamepad() {
    final LXComponent parent = getParent();
    final LX lx = (parent != null) ? parent.getLX() : null;
    if (lx == null) {
      throw new IllegalStateException("GamepadSelector must be added to a component with addParameter() before getGamepad() is called: " + getLabel());
    }
    final int value = getValuei();
    return (value == ANY) ? lx.engine.gamepad.any : lx.engine.gamepad.getGamepad(value - 1);
  }

}
