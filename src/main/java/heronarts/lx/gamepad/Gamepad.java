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

import java.util.Arrays;

/**
 * The state of one gamepad, kept by the {@link LXGamepadEngine}. A gamepad
 * object stands for a slot and exists whether or not a device is connected.
 * While nothing is connected every button is up and every axis is 0.
 */
public class Gamepad {

  public enum Button {
    A("A", "a"),
    B("B", "b"),
    X("X", "x"),
    Y("Y", "y"),
    LEFT_BUMPER("Left Bumper", "leftBumper"),
    RIGHT_BUMPER("Right Bumper", "rightBumper"),
    BACK("Back", "back"),
    START("Start", "start"),
    GUIDE("Guide", "guide"),
    LEFT_THUMB("Left Thumb", "leftThumb"),
    RIGHT_THUMB("Right Thumb", "rightThumb"),
    DPAD_UP("D-Pad Up", "dpadUp"),
    DPAD_RIGHT("D-Pad Right", "dpadRight"),
    DPAD_DOWN("D-Pad Down", "dpadDown"),
    DPAD_LEFT("D-Pad Left", "dpadLeft"),

    // Virtual buttons for the two triggers
    LEFT_TRIGGER("Left Trigger Button", "leftTriggerButton", true),
    RIGHT_TRIGGER("Right Trigger Button", "rightTriggerButton", true);

    public final String label;
    public final String path;
    public final boolean isTriggerButton;
    private final int mask;

    private Button(String label, String path) {
      this(label, path, false);
    }

    private Button(String label, String path, boolean isTriggerButton) {
      this.label = label;
      this.path = path;
      this.isTriggerButton = isTriggerButton;
      this.mask = 1 << ordinal();
    }

    @Override
    public String toString() {
      return this.label;
    }
  }

  public enum Axis {
    LEFT_X("Left X", "leftX", false),
    LEFT_Y("Left Y", "leftY", false),
    RIGHT_X("Right X", "rightX", false),
    RIGHT_Y("Right Y", "rightY", false),
    LEFT_TRIGGER("Left Trigger", "leftTrigger", true),
    RIGHT_TRIGGER("Right Trigger", "rightTrigger", true);

    public final String label;
    public final String path;
    public final boolean isTrigger;

    private Axis(String label, String path, boolean isTrigger) {
      this.label = label;
      this.path = path;
      this.isTrigger = isTrigger;
    }

    @Override
    public String toString() {
      return this.label;
    }
  }

  /**
   * Index of the gamepad that merges all the connected gamepads
   */
  public static final int ANY_INDEX = -1;

  private final int index;

  private boolean connected = false;
  private String name = "";

  // One bit per button
  private int down = 0;
  private int pressed = 0;
  private int released = 0;
  private int pendingPressed = 0;
  private int pendingReleased = 0;

  private final float[] rawAxes = new float[Axis.values().length];
  private final float[] axes = new float[Axis.values().length];

  private double idleMs = Double.POSITIVE_INFINITY;

  Gamepad(int index) {
    this.index = index;
  }

  /**
   * Index of the slot of this gamepad
   *
   * @return Slot index starting from 0, or ANY_INDEX for the merged gamepad
   */
  public int getIndex() {
    return this.index;
  }

  public boolean isConnected() {
    return this.connected;
  }

  /**
   * Name of the connected device
   *
   * @return Device name, empty if not connected or if the name is not known
   */
  public String getName() {
    return this.name;
  }

  /**
   * Position of a stick axis or trigger, 0 when inside the deadzone
   *
   * @param axis Axis
   * @return For a stick -1 to 1, right and up are positive. For a trigger 0 to 1.
   */
  public double getAxis(Axis axis) {
    return this.axes[axis.ordinal()];
  }

  /**
   * Position of a stick axis or trigger, 0 when inside the deadzone
   *
   * @param axis Axis
   * @return For a stick -1 to 1, right and up are positive. For a trigger 0 to 1.
   */
  public float getAxisf(Axis axis) {
    return this.axes[axis.ordinal()];
  }

  /**
   * Whether a button is held down now
   *
   * @param button Button
   * @return true if the button is down
   */
  public boolean isDown(Button button) {
    return (this.down & button.mask) != 0;
  }

  /**
   * Whether a button went down since the previous engine frame. This is true
   * for one frame, also for a press and release that both fell between two frames.
   *
   * @param button Button
   * @return true if the button was pressed
   */
  public boolean wasPressed(Button button) {
    return (this.pressed & button.mask) != 0;
  }

  /**
   * Whether a button came up since the previous engine frame. This is true
   * for one frame, also when the gamepad was disconnected with the button held.
   *
   * @param button Button
   * @return true if the button was released
   */
  public boolean wasReleased(Button button) {
    return (this.released & button.mask) != 0;
  }

  /**
   * Time since the gamepad was last touched.
   *
   * @return Milliseconds, or infinite if not touched since it was connected
   */
  public double getIdleMs() {
    return this.idleMs;
  }

  /**
   * Mark as connected. Returns true if the connection or the name changed.
   */
  boolean setConnected(String name) {
    final String connectedName = (name != null) ? name : "";
    if (this.connected && this.name.equals(connectedName)) {
      return false;
    }
    this.connected = true;
    this.name = connectedName;
    return true;
  }

  void disconnect() {
    this.connected = false;
    this.name = "";
    this.pendingReleased |= this.down;
    this.down = 0;
    Arrays.fill(this.axes, 0);
    Arrays.fill(this.rawAxes, 0);
    this.idleMs = Double.POSITIVE_INFINITY;
  }

  /**
   * Set a button state. Returns true if the state changed.
   */
  boolean setButton(Button button, boolean down) {
    if (isDown(button) == down) {
      return false;
    }
    if (down) {
      this.down |= button.mask;
      this.pendingPressed |= button.mask;
    } else {
      this.down &= ~button.mask;
      this.pendingReleased |= button.mask;
    }
    return true;
  }

  /**
   * Set an axis state. Returns true if the axis changed.
   */
  boolean setAxis(Axis axis, float value) {
    if (this.axes[axis.ordinal()] == value) {
      return false;
    }
    this.axes[axis.ordinal()] = value;
    return true;
  }

  float getRawAxis(Axis axis) {
    return this.rawAxes[axis.ordinal()];
  }

  /**
   * Set the axis value reported from the device. Returns true if it changed.
   */
  boolean setRawAxis(Axis axis, float value) {
    if (this.rawAxes[axis.ordinal()] == value) {
      return false;
    }
    this.rawAxes[axis.ordinal()] = value;
    return true;
  }

  private boolean isTouched() {
    if ((this.down | this.pressed) != 0) {
      return true;
    }
    for (float axis : this.axes) {
      if (axis != 0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Apply pending button activity and count idle time
   */
  void loop(double deltaMs) {
    this.pressed = this.pendingPressed;
    this.released = this.pendingReleased;
    this.pendingPressed = 0;
    this.pendingReleased = 0;
    if (isTouched()) {
      this.idleMs = 0;
    } else {
      this.idleMs += deltaMs;
    }
  }

}
