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
import java.util.List;

import heronarts.lx.LXCategory;
import heronarts.lx.modulator.LXModulator;
import heronarts.lx.modulator.LXTriggerSource;
import heronarts.lx.osc.LXOscComponent;
import heronarts.lx.parameter.BooleanParameter;
import heronarts.lx.parameter.BoundedParameter;
import heronarts.lx.parameter.LXListenableNormalizedParameter;
import heronarts.lx.parameter.LXParameter;
import heronarts.lx.parameter.StringParameter;

/**
 * Presents the controls on a gamepad as sources for modulation and trigger mappings.
 */
@LXModulator.Global("Gamepad")
@LXModulator.Device("Gamepad")
@LXCategory(LXCategory.OTHER)
public class GamepadModulator extends LXModulator implements LXOscComponent, LXTriggerSource {

  private static final Gamepad.Axis[] AXES = Gamepad.Axis.values();
  private static final Gamepad.Button[] BUTTONS = Gamepad.Button.values();

  public final GamepadSelector gamepad =
    new GamepadSelector("Gamepad")
    .setDescription("Which gamepad this modulator follows");

  public final BooleanParameter connected =
    new BooleanParameter("Connected", false)
      .setDescription("On while the gamepad is connected");

  public final StringParameter deviceName =
    new StringParameter("Device", "")
      .setDescription("Name of the connected gamepad");

  public final BoundedParameter timeoutSecs =
    new BoundedParameter("Timeout", 10, 0.1, 600)
    .setUnits(BoundedParameter.Units.SECONDS)
    .setDescription("How long In Use stays on after the gamepad was last touched");

  public final BooleanParameter inUse =
    new BooleanParameter("In Use", false)
    .setDescription("On from when the gamepad is touched until the timeout has passed");

  private final BoundedParameter[] axes = new BoundedParameter[AXES.length];
  private final BooleanParameter[] buttons = new BooleanParameter[BUTTONS.length];
  private final List<LXListenableNormalizedParameter> outputs = new ArrayList<>();

  public GamepadModulator() {
    this("Gamepad");
  }

  public GamepadModulator(String label) {
    super(label);
    addParameter("gamepad", this.gamepad);
    addParameter("timeoutSecs", this.timeoutSecs);
    for (Gamepad.Axis axis : AXES) {
      this.axes[axis.ordinal()] = addOutput(axis.path,
        new BoundedParameter(axis.label, 0, axis.isTrigger ? 0 : -1, 1)
        .setPolarity(axis.isTrigger ? LXParameter.Polarity.UNIPOLAR : LXParameter.Polarity.BIPOLAR)
        .setDescription("Position of gamepad " + axis.label)
      );
    }
    for (Gamepad.Button button : BUTTONS) {
      this.buttons[button.ordinal()] = addOutput(button.path,
        new BooleanParameter(button.label, false)
        .setMode(BooleanParameter.Mode.MOMENTARY)
        .setDescription("On while gamepad " + button.label + " is pressed")
      );
    }
    addOutput("connected", this.connected);
    addOutput("inUse", this.inUse);
    setMappingSource(false);
  }

  private <T extends LXListenableNormalizedParameter> T addOutput(String path, T output) {
    output.setSerializable(false);
    addParameter(path, output);
    this.outputs.add(output);
    return output;
  }

  /**
   * Gets the parameter for a stick axis or trigger
   *
   * @param axis Axis
   * @return For a stick -1 to 1, right and up are positive. For a trigger 0 to 1.
   */
  public BoundedParameter getAxisParameter(Gamepad.Axis axis) {
    return this.axes[axis.ordinal()];
  }

  /**
   * Gets the parameter for a button
   *
   * @param button Button
   * @return Parameter that is on while the button is pressed
   */
  public BooleanParameter getButtonParameter(Gamepad.Button button) {
    return this.buttons[button.ordinal()];
  }

  @Override
  public boolean isSnapshotControl(LXParameter parameter) {
    return !this.outputs.contains(parameter) && super.isSnapshotControl(parameter);
  }

  @Override
  public boolean isClipAutomationControl(LXListenableNormalizedParameter parameter) {
    return !this.outputs.contains(parameter) && super.isClipAutomationControl(parameter);
  }

  @Override
  public BooleanParameter getTriggerSource() {
    return null;
  }

  @Override
  protected void onStop() {
    super.onStop();
    for (LXListenableNormalizedParameter output : this.outputs) {
      output.reset();
    }
    this.deviceName.reset();
  }

  @Override
  protected double computeValue(double deltaMs) {
    final Gamepad gamepad = this.gamepad.getGamepad();
    for (Gamepad.Axis axis : AXES) {
      this.axes[axis.ordinal()].setValue(gamepad.getAxis(axis));
    }
    for (Gamepad.Button button : BUTTONS) {
      // A tap shorter than a frame stays on for one frame
      this.buttons[button.ordinal()].setValue(gamepad.isDown(button) || gamepad.wasPressed(button));
    }
    this.connected.setValue(gamepad.isConnected());
    this.inUse.setValue(gamepad.getIdleMs() < 1000 * this.timeoutSecs.getValue());
    this.deviceName.setValue(gamepad.getName());
    return 0;
  }

}
