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

import com.google.gson.JsonObject;

import heronarts.lx.LX;
import heronarts.lx.LXComponent;
import heronarts.lx.LXLoopTask;
import heronarts.lx.parameter.BoundedParameter;
import heronarts.lx.parameter.LXParameter;
import heronarts.lx.utils.LXUtils;

/**
 * Holds the state of the gamepads. LX has no gamepad hardware access of its
 * own: the application feeds this engine through its {@link Input}, and
 * patterns, effects, modulators and plugins read the gamepads from it.
 * Everything here is for the engine thread.
 */
public class LXGamepadEngine extends LXComponent implements LXLoopTask {

  public static final int NUM_GAMEPADS = 16;

  // A trigger is also a button: down above the first value, up again below the second
  private static final float TRIGGER_BUTTON_DOWN = 0.25f;
  private static final float TRIGGER_BUTTON_UP = 0.05f;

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
     * @param button Button (not including the trigger virtual buttons)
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
     *        The engine applies the deadzone.
     */
    public void axis(int index, Gamepad.Axis axis, float value) {
      if (this.engine != null) {
        this.engine.inputAxis(index, axis, value);
      }
    }
  }

  public final BoundedParameter deadzone =
    new BoundedParameter("Deadzone", 0.1, 0, 0.5)
    .setDescription("Deflection below which a gamepad stick or trigger reads as 0");

  /**
   * All the connected gamepads merged into one. A button is down if it is down
   * on any gamepad, a trigger has the largest value of any gamepad, and each
   * stick follows the gamepad that deflects it furthest. Its name is that of
   * the first connected gamepad, and its idle time counts from the last touch
   * of any gamepad.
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
    addParameter("deadzone", this.deadzone);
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

  @Override
  public void onParameterChanged(LXParameter p) {
    super.onParameterChanged(p);
    if (p == this.deadzone) {
      for (Gamepad gamepad : this.gamepads) {
        updateStick(gamepad, Gamepad.Axis.LEFT_X, Gamepad.Axis.LEFT_Y);
        updateStick(gamepad, Gamepad.Axis.RIGHT_X, Gamepad.Axis.RIGHT_Y);
        updateTrigger(gamepad, Gamepad.Axis.LEFT_TRIGGER, Gamepad.Button.LEFT_TRIGGER);
        updateTrigger(gamepad, Gamepad.Axis.RIGHT_TRIGGER, Gamepad.Button.RIGHT_TRIGGER);
      }
    }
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
   * Input: a button was pressed or released. Not including trigger virtual buttons.
   */
  void inputButton(int index, Gamepad.Button button, boolean down) {
    final Gamepad gamepad = getInputGamepad(index);
    if ((gamepad != null) && (button != null) && !button.isTriggerButton) {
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
      if (gamepad.setRawAxis(axis, LXUtils.constrainf(value, axis.isTrigger ? 0 : -1, 1))) {
        updateAxis(gamepad, axis);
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

  /**
   * Applies the deadzone to the raw value of an axis
   */
  private void updateAxis(Gamepad gamepad, Gamepad.Axis axis) {
    switch (axis) {
    case LEFT_X, LEFT_Y -> updateStick(gamepad, Gamepad.Axis.LEFT_X, Gamepad.Axis.LEFT_Y);
    case RIGHT_X, RIGHT_Y -> updateStick(gamepad, Gamepad.Axis.RIGHT_X, Gamepad.Axis.RIGHT_Y);
    case LEFT_TRIGGER -> updateTrigger(gamepad, Gamepad.Axis.LEFT_TRIGGER, Gamepad.Button.LEFT_TRIGGER);
    case RIGHT_TRIGGER -> updateTrigger(gamepad, Gamepad.Axis.RIGHT_TRIGGER, Gamepad.Button.RIGHT_TRIGGER);
    }
  }

  /**
   * The deadzone of a stick is a circle, and the rest of its travel is rescaled to start from 0
   */
  private void updateStick(Gamepad gamepad, Gamepad.Axis x, Gamepad.Axis y) {
    final float deadzone = this.deadzone.getValuef();
    final float rawX = gamepad.getRawAxis(x);
    final float rawY = gamepad.getRawAxis(y);
    final float deflection = LXUtils.distf(0, 0, rawX, rawY);
    float stickX = 0;
    float stickY = 0;
    if (deflection > deadzone) {
      final float scale = (deflection - deadzone) / ((1 - deadzone) * deflection);
      stickX = LXUtils.constrainf(rawX * scale, -1, 1);
      stickY = LXUtils.constrainf(rawY * scale, -1, 1);
    }
    final boolean changedX = gamepad.setAxis(x, stickX);
    final boolean changedY = gamepad.setAxis(y, stickY);
    if (changedX || changedY) {
      updateAnyStick(x, y);
    }
  }

  /**
   * Applies the deadzone to a trigger, and checks for virtual button change
   */
  private void updateTrigger(Gamepad gamepad, Gamepad.Axis trigger, Gamepad.Button button) {
    final float deadzone = this.deadzone.getValuef();
    final float raw = gamepad.getRawAxis(trigger);
    final float value = (raw > deadzone) ? (raw - deadzone) / (1 - deadzone) : 0;
    if (gamepad.setAxis(trigger, value)) {
      updateAnyTrigger(trigger);
      final boolean down = gamepad.isDown(button) ? (value >= TRIGGER_BUTTON_UP) : (value > TRIGGER_BUTTON_DOWN);
      if (gamepad.setButton(button, down)) {
        updateAnyButton(button);
      }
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
      gamepad.loop(deltaMs);
    }
    this.any.loop(deltaMs);
  }

  @Override
  public void load(LX lx, JsonObject obj) {
    super.load(lx, obj);
    if (obj.has(LXComponent.KEY_RESET)) {
      this.deadzone.reset();
    }
  }

}
