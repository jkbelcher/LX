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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import heronarts.lx.LX;
import heronarts.lx.LXComponent;
import heronarts.lx.LXLoopTask;
import heronarts.lx.utils.LXUtils;

/**
 * Holds the state of the gamepads. LX has no gamepad hardware access of its
 * own: the application feeds this engine through its {@link Input}, and
 * patterns, effects, modulators and plugins read the gamepads from it.
 * Everything here is for the engine thread.
 */
public class LXGamepadEngine extends LXComponent implements LXLoopTask {

  public static final int NUM_GAMEPADS = 16;

  /**
   * Passes gamepad input to the engine.
   */
  public static class Input {

    private LXGamepadEngine engine = null;

    /**
     * A device was connected, or its name has become known.
     *
     * @param index Slot index, starting from 0
     * @param name Device name, may be null
     */
    public void connected(int index, String name) {
      if (this.engine != null) {
        this.engine.inputConnected(index, name);
      }
    }

    /**
     * A device was disconnected. Its buttons are released and its axes return to 0.
     *
     * @param index Slot index, starting from 0
     */
    public void disconnected(int index) {
      if (this.engine != null) {
        this.engine.inputDisconnected(index);
      }
    }

    /**
     * A button was pressed or released
     *
     * @param index Slot index, starting from 0
     * @param button Button
     * @param down Whether the button is down
     */
    public void button(int index, Gamepad.Button button, boolean down) {
      if (this.engine != null) {
        this.engine.inputButton(index, button, down);
      }
    }

    /**
     * A stick axis or trigger moved
     *
     * @param index Slot index, starting from 0
     * @param axis Axis
     * @param value For a stick -1 to 1, right and up are positive. For a trigger 0 to 1.
     */
    public void axis(int index, Gamepad.Axis axis, float value) {
      if (this.engine != null) {
        this.engine.inputAxis(index, axis, value);
      }
    }
  }

  /**
   * All the connected gamepads merged into one. A button is down if it is down
   * on any gamepad, a trigger has the largest value of any gamepad, and each
   * stick follows the gamepad that deflects it furthest. Its name is that of
   * the first connected gamepad.
   */
  public final Gamepad any = new Gamepad(Gamepad.ANY_INDEX);

  private final List<Gamepad> mutableGamepads = new ArrayList<>(NUM_GAMEPADS);
  /**
   * The gamepad slots. There are always NUM_GAMEPADS of them, a device takes
   * a free slot when it connects and gives it up when it disconnects.
   */
  public final List<Gamepad> gamepads = Collections.unmodifiableList(this.mutableGamepads);

  public LXGamepadEngine(LX lx, Input input) {
    super(lx);
    input.engine = this;
    for (int i = 0; i < NUM_GAMEPADS; ++i) {
      this.mutableGamepads.add(new Gamepad(i));
    }
  }

  /**
   * Gets the gamepad of a slot
   *
   * @param index Slot index, starting from 0
   * @return Gamepad
   */
  public Gamepad getGamepad(int index) {
    if ((index < 0) || (index >= NUM_GAMEPADS)) {
      throw new IllegalArgumentException("Gamepad index must be from 0 to " + (NUM_GAMEPADS - 1) + ": " + index);
    }
    return this.gamepads.get(index);
  }

  /**
   * Input: a device was connected, or its name has become known
   */
  void inputConnected(int index, String name) {
    final Gamepad gamepad = getInputGamepad(index);
    if ((gamepad != null) && gamepad.setConnected(name)) {
      updateAny();
    }
  }

  /**
   * Input: a device was disconnected
   */
  void inputDisconnected(int index) {
    final Gamepad gamepad = getInputGamepad(index);
    if ((gamepad != null) && gamepad.isConnected()) {
      gamepad.disconnect();
      updateAny();
    }
  }

  /**
   * Input: a button was pressed or released
   */
  void inputButton(int index, Gamepad.Button button, boolean down) {
    final Gamepad gamepad = getInputGamepad(index);
    if ((gamepad != null) && (button != null)) {
      connect(gamepad);
      if (gamepad.setButton(button, down)) {
        updateAnyButton(button);
      }
    }
  }

  /**
   * Input: a stick axis or trigger moved
   */
  void inputAxis(int index, Gamepad.Axis axis, float value) {
    final Gamepad gamepad = getInputGamepad(index);
    if ((gamepad != null) && (axis != null) && !Float.isNaN(value)) {
      connect(gamepad);
      if (gamepad.setAxis(axis, LXUtils.constrainf(value, axis.isTrigger ? 0 : -1, 1))) {
        updateAnyAxis(axis);
      }
    }
  }

  /**
   * Returns the slot that input is for, null if there is no such slot
   */
  private Gamepad getInputGamepad(int index) {
    return ((index >= 0) && (index < NUM_GAMEPADS)) ? this.gamepads.get(index) : null;
  }

  /**
   * Input for a slot that is not connected connects it, with no name
   */
  private void connect(Gamepad gamepad) {
    if (!gamepad.isConnected()) {
      gamepad.setConnected(null);
      updateAny();
    }
  }

  private void updateAny() {
    Gamepad first = null;
    for (Gamepad gamepad : this.gamepads) {
      if (gamepad.isConnected()) {
        first = gamepad;
        break;
      }
    }
    if (first != null) {
      this.any.setConnected(first.getName());
    } else {
      this.any.disconnect();
    }
    for (Gamepad.Button button : Gamepad.Button.values()) {
      updateAnyButton(button);
    }
    updateAnyStick(Gamepad.Axis.LEFT_X, Gamepad.Axis.LEFT_Y);
    updateAnyStick(Gamepad.Axis.RIGHT_X, Gamepad.Axis.RIGHT_Y);
    updateAnyTrigger(Gamepad.Axis.LEFT_TRIGGER);
    updateAnyTrigger(Gamepad.Axis.RIGHT_TRIGGER);
  }

  private void updateAnyButton(Gamepad.Button button) {
    boolean down = false;
    for (Gamepad gamepad : this.gamepads) {
      down |= gamepad.isDown(button);
    }
    this.any.setButton(button, down);
  }

  private void updateAnyAxis(Gamepad.Axis axis) {
    switch (axis) {
    case LEFT_X, LEFT_Y -> {
      updateAnyStick(Gamepad.Axis.LEFT_X, Gamepad.Axis.LEFT_Y);
    }
    case RIGHT_X, RIGHT_Y -> {
      updateAnyStick(Gamepad.Axis.RIGHT_X, Gamepad.Axis.RIGHT_Y);
    }
    case LEFT_TRIGGER, RIGHT_TRIGGER -> {
      updateAnyTrigger(axis);
    }
    }
  }

  /**
   * Both axes come from the same gamepad, so that the direction is one a person chose
   */
  private void updateAnyStick(Gamepad.Axis x, Gamepad.Axis y) {
    float stickX = 0;
    float stickY = 0;
    float max = 0;
    for (Gamepad gamepad : this.gamepads) {
      final float gamepadX = gamepad.getAxisf(x);
      final float gamepadY = gamepad.getAxisf(y);
      final float deflection = gamepadX * gamepadX + gamepadY * gamepadY;
      if (deflection > max) {
        max = deflection;
        stickX = gamepadX;
        stickY = gamepadY;
      }
    }
    this.any.setAxis(x, stickX);
    this.any.setAxis(y, stickY);
  }

  private void updateAnyTrigger(Gamepad.Axis trigger) {
    float value = 0;
    for (Gamepad gamepad : this.gamepads) {
      value = Math.max(value, gamepad.getAxisf(trigger));
    }
    this.any.setAxis(trigger, value);
  }

  /**
   * Invoked by the engine once per frame, before anything that reads the
   * gamepads runs. Not for use by anything else.
   */
  @Override
  public void loop(double deltaMs) {
    for (Gamepad gamepad : this.gamepads) {
      gamepad.loop();
    }
    this.any.loop();
  }

}
