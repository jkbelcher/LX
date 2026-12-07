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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;

import heronarts.lx.LX;
import heronarts.lx.LXComponent;
import heronarts.lx.LXSerializable;
import heronarts.lx.mixer.LXChannel;
import heronarts.lx.modulation.LXCompoundModulation;
import heronarts.lx.modulation.LXModulationEngine;
import heronarts.lx.modulation.LXTriggerModulation;
import heronarts.lx.modulator.LXModulator;
import heronarts.lx.osc.LXOscComponent;
import heronarts.lx.parameter.BooleanParameter;
import heronarts.lx.parameter.BoundedParameter;
import heronarts.lx.parameter.CompoundParameter;
import heronarts.lx.parameter.LXListenableNormalizedParameter;
import heronarts.lx.parameter.LXParameter;
import heronarts.lx.parameter.LXParameterListener;
import heronarts.lx.pattern.LXPattern;
import heronarts.lx.snapshot.LXGlobalSnapshot;
import heronarts.lx.snapshot.LXSnapshot;

/**
 * Drives the gamepad engine with made-up input, one engine frame at a time.
 * This is the only test class that boots LX: two LX instances in one JVM can
 * deadlock in the audio and MIDI device scans.
 */
public class LXGamepadEngineTest {

  private static final float EPSILON = 1e-6f;

  /**
   * Counts the frames in which button A reads as pressed or released
   */
  private static class Reader {

    private int frames = 0;
    private int pressed = 0;
    private int released = 0;

    private void read(Gamepad gamepad) {
      ++this.frames;
      if (gamepad.wasPressed(Gamepad.Button.A)) {
        ++this.pressed;
      }
      if (gamepad.wasReleased(Gamepad.Button.A)) {
        ++this.released;
      }
    }

    private void reset() {
      this.frames = 0;
      this.pressed = 0;
      this.released = 0;
    }
  }

  public static class ReaderPattern extends LXPattern {

    public final GamepadSelector gamepad =
      new GamepadSelector("Gamepad");

    // Targets for the mappings of the gamepad modulator
    public final BooleanParameter toggle =
      new BooleanParameter("Toggle", false);

    public final CompoundParameter level =
      new CompoundParameter("Level", 0.5);

    public final CompoundParameter amount =
      new CompoundParameter("Amount", 0);

    private final Reader reader = new Reader();

    public ReaderPattern(LX lx) {
      super(lx);
      addParameter("gamepad", this.gamepad);
      addParameter("toggle", this.toggle);
      addParameter("level", this.level);
      addParameter("amount", this.amount);
    }

    @Override
    protected void run(double deltaMs) {
      this.reader.read(this.gamepad.getGamepad());
    }
  }

  public static class ReaderModulator extends LXModulator {

    private final Reader reader = new Reader();

    public ReaderModulator() {
      super("Reader");
    }

    @Override
    protected double computeValue(double deltaMs) {
      this.reader.read(this.lx.engine.gamepad.any);
      return 0;
    }
  }

  /**
   * Stands for the application class: only a subclass of LX can reach the gamepad input
   */
  private static class App extends LX {

    private App(Flags flags) {
      super(flags);
    }

    private LXGamepadEngine.Input getGamepadInput() {
      return this.gamepadInput;
    }
  }

  @TempDir
  static File mediaDir;

  private static LX lx;
  private static LXGamepadEngine engine;
  private static LXGamepadEngine.Input input;

  private static ReaderPattern pattern;
  private static ReaderModulator modulator;
  private static final Reader loopTask = new Reader();

  @BeforeAll
  static void bootLX() {
    final LX.Flags flags = new LX.Flags();
    flags.mediaPath = mediaDir.getPath();
    flags.loadPreferences = false;
    final App app = new App(flags);
    lx = app;
    engine = lx.engine.gamepad;
    input = app.getGamepadInput();

    // Three kinds of reader, at three different points of the engine frame
    pattern = new ReaderPattern(lx);
    final LXChannel channel = lx.engine.mixer.addChannel(new LXPattern[] { pattern });
    channel.fader.setValue(1);
    modulator = lx.engine.modulation.startModulator(new ReaderModulator());
    lx.engine.addLoopTask(deltaMs -> {
      loopTask.read(engine.any);
    });
  }

  @AfterAll
  static void disposeLX() {
    lx.dispose();
  }

  @BeforeEach
  void resetGamepads() {
    for (int i = 0; i < LXGamepadEngine.NUM_GAMEPADS; ++i) {
      engine.inputDisconnected(i);
    }
    pattern.gamepad.setValue(GamepadSelector.ANY);
    pattern.toggle.reset();
    pattern.level.reset();
    pattern.amount.reset();

    // No deadzone unless a test sets one, so that the values it gives pass through unchanged
    engine.deadzone.setValue(0);
    lx.engine.setFixedDeltaMs(0);
    lx.engine.speed.reset();

    // One frame reports the releases of the disconnect, the next is clean
    lx.engine.run();
    lx.engine.run();
    pattern.reader.reset();
    modulator.reader.reset();
    loopTask.reset();
  }

  @AfterEach
  void removeGamepadModulators() {
    for (LXModulationEngine modulation : new LXModulationEngine[] { lx.engine.modulation, pattern.modulation }) {
      for (LXModulator added : new ArrayList<>(modulation.modulators)) {
        if (added instanceof GamepadModulator) {
          modulation.removeModulator(added);
        }
      }
    }
  }

  private static GamepadModulator startGamepadModulator() {
    return lx.engine.modulation.startModulator(new GamepadModulator());
  }

  /**
   * Every parameter of the modulator that follows the gamepad
   */
  private static List<LXListenableNormalizedParameter> outputs(GamepadModulator gamepadModulator) {
    final List<LXListenableNormalizedParameter> outputs = new ArrayList<>();
    for (Gamepad.Axis axis : Gamepad.Axis.values()) {
      outputs.add(gamepadModulator.getAxisParameter(axis));
    }
    for (Gamepad.Button button : Gamepad.Button.values()) {
      outputs.add(gamepadModulator.getButtonParameter(button));
    }
    outputs.add(gamepadModulator.connected);
    outputs.add(gamepadModulator.inUse);
    return outputs;
  }

  private static void assertNeutral(GamepadModulator gamepadModulator) {
    for (LXListenableNormalizedParameter output : outputs(gamepadModulator)) {
      assertEquals(0, output.getValue(), EPSILON, output.getPath());
    }
    assertEquals("", gamepadModulator.deviceName.getString());
  }

  private static void assertIdleMs(double idleMs, Gamepad ... gamepads) {
    for (Gamepad gamepad : gamepads) {
      assertEquals(idleMs, gamepad.getIdleMs(), EPSILON, "idle time of gamepad " + gamepad.getIndex());
    }
  }

  private static void assertReaders(int frames, int pressed, int released) {
    for (Reader reader : new Reader[] { pattern.reader, modulator.reader, loopTask }) {
      assertEquals(frames, reader.frames, "frames");
      assertEquals(pressed, reader.pressed, "pressed");
      assertEquals(released, reader.released, "released");
    }
  }

  @Test
  void stateFollowsInput() {
    final Gamepad gamepad = engine.getGamepad(2);
    assertEquals(2, gamepad.getIndex());
    assertEquals(Gamepad.ANY_INDEX, engine.any.getIndex());
    assertEquals(LXGamepadEngine.NUM_GAMEPADS, engine.gamepads.size());
    assertSame(gamepad, engine.gamepads.get(2));
    assertFalse(gamepad.isConnected());
    assertEquals("", gamepad.getName());

    engine.inputConnected(2, "Test Pad");
    assertTrue(gamepad.isConnected());
    assertEquals("Test Pad", gamepad.getName());

    engine.inputButton(2, Gamepad.Button.X, true);
    engine.inputAxis(2, Gamepad.Axis.LEFT_Y, 0.5f);
    engine.inputAxis(2, Gamepad.Axis.RIGHT_TRIGGER, 0.25f);
    assertTrue(gamepad.isDown(Gamepad.Button.X));
    assertFalse(gamepad.isDown(Gamepad.Button.Y));
    assertEquals(0.5f, gamepad.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
    assertEquals(0.5, gamepad.getAxis(Gamepad.Axis.LEFT_Y), EPSILON);
    assertEquals(0.25f, gamepad.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);

    engine.inputButton(2, Gamepad.Button.X, false);
    assertFalse(gamepad.isDown(Gamepad.Button.X));

    // No other slot was touched
    assertFalse(engine.getGamepad(0).isConnected());
    assertFalse(engine.getGamepad(3).isConnected());
  }

  @Test
  void inputConnectsASlotThatIsNotConnected() {
    engine.inputButton(4, Gamepad.Button.B, true);
    assertTrue(engine.getGamepad(4).isConnected());
    assertEquals("", engine.getGamepad(4).getName());
    assertTrue(engine.getGamepad(4).isDown(Gamepad.Button.B));
    assertTrue(engine.any.isConnected());

    engine.inputAxis(5, Gamepad.Axis.RIGHT_X, -1);
    assertTrue(engine.getGamepad(5).isConnected());

    // The name can arrive afterwards
    engine.inputConnected(4, "Late Name");
    assertEquals("Late Name", engine.getGamepad(4).getName());
    assertTrue(engine.getGamepad(4).isDown(Gamepad.Button.B));
  }

  @Test
  void disconnectReleasesButtonsAndCentersAxes() {
    final Gamepad gamepad = engine.getGamepad(0);
    engine.inputConnected(0, "Test Pad");
    engine.inputButton(0, Gamepad.Button.A, true);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0.75f);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 1);
    lx.engine.run();
    lx.engine.run();
    assertReaders(2, 1, 0);

    engine.inputDisconnected(0);
    for (Gamepad disconnected : new Gamepad[] { gamepad, engine.any }) {
      assertFalse(disconnected.isConnected());
      assertEquals("", disconnected.getName());
      assertFalse(disconnected.isDown(Gamepad.Button.A));
      assertEquals(0f, disconnected.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
      assertEquals(0f, disconnected.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    }

    // The release is reported like any other, for one frame
    lx.engine.run();
    assertTrue(gamepad.wasReleased(Gamepad.Button.A));
    assertTrue(engine.any.wasReleased(Gamepad.Button.A));
    assertReaders(3, 1, 1);
    lx.engine.run();
    assertFalse(gamepad.wasReleased(Gamepad.Button.A));
    assertFalse(engine.any.wasReleased(Gamepad.Button.A));
    assertReaders(4, 1, 1);

    // A second disconnect changes nothing
    engine.inputDisconnected(0);
    lx.engine.run();
    assertReaders(5, 1, 1);
  }

  @Test
  void badInputIsIgnored() {
    engine.inputConnected(0, "Test Pad");
    assertDoesNotThrow(() -> {
      engine.inputConnected(-1, "Nowhere");
      engine.inputConnected(LXGamepadEngine.NUM_GAMEPADS, "Nowhere");
      engine.inputConnected(1, null);
      engine.inputDisconnected(-1);
      engine.inputDisconnected(LXGamepadEngine.NUM_GAMEPADS);
      engine.inputButton(-1, Gamepad.Button.A, true);
      engine.inputButton(LXGamepadEngine.NUM_GAMEPADS, Gamepad.Button.A, true);
      engine.inputButton(0, null, true);
      engine.inputAxis(-1, Gamepad.Axis.LEFT_X, 1);
      engine.inputAxis(LXGamepadEngine.NUM_GAMEPADS, Gamepad.Axis.LEFT_X, 1);
      engine.inputAxis(0, null, 1);
      engine.inputAxis(0, Gamepad.Axis.LEFT_X, Float.NaN);
    });
    assertFalse(engine.any.isDown(Gamepad.Button.A));
    assertEquals(0f, engine.getGamepad(0).getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertTrue(engine.getGamepad(1).isConnected());
    assertEquals("", engine.getGamepad(1).getName());

    // Values outside the range of an axis are brought into it
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 5);
    engine.inputAxis(0, Gamepad.Axis.LEFT_Y, -5);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, -1);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 5);
    assertEquals(1f, engine.getGamepad(0).getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(-1f, engine.getGamepad(0).getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
    assertEquals(0f, engine.getGamepad(0).getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    assertEquals(1f, engine.getGamepad(0).getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);

    // Reading a slot that does not exist is a mistake in the caller
    assertThrows(IllegalArgumentException.class, () -> {
      engine.getGamepad(-1);
    });
    assertThrows(IllegalArgumentException.class, () -> {
      engine.getGamepad(LXGamepadEngine.NUM_GAMEPADS);
    });
  }

  @Test
  void pressLastsOneFrameForEveryReader() {
    final Gamepad gamepad = engine.getGamepad(0);
    engine.inputConnected(0, "Test Pad");
    engine.inputButton(0, Gamepad.Button.A, true);

    // Down is immediate, the press belongs to the frame that follows
    assertTrue(gamepad.isDown(Gamepad.Button.A));
    assertFalse(gamepad.wasPressed(Gamepad.Button.A));
    assertFalse(engine.any.wasPressed(Gamepad.Button.A));

    lx.engine.run();
    assertTrue(gamepad.wasPressed(Gamepad.Button.A));
    assertTrue(engine.any.wasPressed(Gamepad.Button.A));
    assertFalse(gamepad.wasPressed(Gamepad.Button.B));
    assertReaders(1, 1, 0);

    for (int i = 0; i < 3; ++i) {
      lx.engine.run();
      assertFalse(gamepad.wasPressed(Gamepad.Button.A));
      assertFalse(engine.any.wasPressed(Gamepad.Button.A));
      assertTrue(gamepad.isDown(Gamepad.Button.A));
    }
    assertReaders(4, 1, 0);

    // The same input again is not a second press
    engine.inputButton(0, Gamepad.Button.A, true);
    lx.engine.run();
    assertReaders(5, 1, 0);

    engine.inputButton(0, Gamepad.Button.A, false);
    assertFalse(gamepad.isDown(Gamepad.Button.A));
    assertFalse(gamepad.wasReleased(Gamepad.Button.A));
    lx.engine.run();
    assertTrue(gamepad.wasReleased(Gamepad.Button.A));
    assertTrue(engine.any.wasReleased(Gamepad.Button.A));
    assertReaders(6, 1, 1);
    lx.engine.run();
    assertFalse(gamepad.wasReleased(Gamepad.Button.A));
    assertReaders(7, 1, 1);
  }

  @Test
  void tapInsideOneFrameIsSeen() {
    final Gamepad gamepad = engine.getGamepad(0);
    engine.inputConnected(0, "Test Pad");
    engine.inputButton(0, Gamepad.Button.A, true);
    engine.inputButton(0, Gamepad.Button.A, false);

    lx.engine.run();
    for (Gamepad tapped : new Gamepad[] { gamepad, engine.any }) {
      assertTrue(tapped.wasPressed(Gamepad.Button.A));
      assertTrue(tapped.wasReleased(Gamepad.Button.A));
      assertFalse(tapped.isDown(Gamepad.Button.A));
    }
    assertReaders(1, 1, 1);

    lx.engine.run();
    assertFalse(gamepad.wasPressed(Gamepad.Button.A));
    assertFalse(gamepad.wasReleased(Gamepad.Button.A));
    assertReaders(2, 1, 1);
  }

  @Test
  void inputFromAnEngineTaskIsSeenInTheSameFrame() {
    engine.inputConnected(0, "Test Pad");
    lx.engine.addTask(() -> {
      engine.inputButton(0, Gamepad.Button.A, true);
    });
    lx.engine.run();
    assertReaders(1, 1, 0);
    lx.engine.run();
    assertReaders(2, 1, 0);
  }

  @Test
  void anyMergesTheConnectedGamepads() {
    final Gamepad any = engine.any;
    assertFalse(any.isConnected());

    engine.inputConnected(3, "Second");
    assertTrue(any.isConnected());
    assertEquals("Second", any.getName());
    engine.inputConnected(1, "First");
    assertEquals("First", any.getName());

    // Buttons: down while down on any gamepad, one press and one release
    engine.inputButton(1, Gamepad.Button.A, true);
    lx.engine.run();
    assertTrue(any.isDown(Gamepad.Button.A));
    assertReaders(1, 1, 0);
    engine.inputButton(3, Gamepad.Button.A, true);
    engine.inputButton(1, Gamepad.Button.A, false);
    lx.engine.run();
    assertTrue(any.isDown(Gamepad.Button.A));
    assertTrue(engine.getGamepad(3).wasPressed(Gamepad.Button.A));
    assertTrue(engine.getGamepad(1).wasReleased(Gamepad.Button.A));
    assertReaders(2, 1, 0);
    engine.inputButton(3, Gamepad.Button.A, false);
    lx.engine.run();
    assertFalse(any.isDown(Gamepad.Button.A));
    assertReaders(3, 1, 1);

    // Triggers: the largest
    engine.inputAxis(1, Gamepad.Axis.LEFT_TRIGGER, 0.3f);
    engine.inputAxis(3, Gamepad.Axis.LEFT_TRIGGER, 0.8f);
    assertEquals(0.8f, any.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    engine.inputAxis(3, Gamepad.Axis.LEFT_TRIGGER, 0.1f);
    assertEquals(0.3f, any.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    assertEquals(0f, any.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);

    // Sticks: both axes from the gamepad that deflects the stick furthest
    engine.inputAxis(1, Gamepad.Axis.LEFT_X, 0.2f);
    engine.inputAxis(1, Gamepad.Axis.LEFT_Y, 0.1f);
    engine.inputAxis(3, Gamepad.Axis.LEFT_X, -0.9f);
    assertEquals(-0.9f, any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0f, any.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
    engine.inputAxis(3, Gamepad.Axis.LEFT_Y, 0.3f);
    assertEquals(-0.9f, any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.3f, any.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
    engine.inputAxis(3, Gamepad.Axis.LEFT_X, 0);
    engine.inputAxis(3, Gamepad.Axis.LEFT_Y, 0);
    assertEquals(0.2f, any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.1f, any.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
    assertEquals(0f, any.getAxisf(Gamepad.Axis.RIGHT_X), EPSILON);

    // A gamepad that goes away takes its input with it
    engine.inputButton(1, Gamepad.Button.Y, true);
    engine.inputDisconnected(1);
    assertTrue(any.isConnected());
    assertEquals("Second", any.getName());
    assertFalse(any.isDown(Gamepad.Button.Y));
    assertEquals(0f, any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.1f, any.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    engine.inputDisconnected(3);
    assertFalse(any.isConnected());
    assertEquals("", any.getName());
    assertEquals(0f, any.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
  }

  @Test
  void selectorChoosesTheGamepad() {
    final GamepadSelector selector = pattern.gamepad;
    assertEquals(1 + LXGamepadEngine.NUM_GAMEPADS, selector.getOptions().length);
    assertEquals("Any", selector.getOption());
    assertSame(engine.any, selector.getGamepad());

    selector.setValue(1);
    assertEquals("1", selector.getOption());
    assertSame(engine.getGamepad(0), selector.getGamepad());

    selector.setValue(LXGamepadEngine.NUM_GAMEPADS);
    assertEquals("16", selector.getOption());
    assertSame(engine.getGamepad(LXGamepadEngine.NUM_GAMEPADS - 1), selector.getGamepad());

    // The pattern reads the slot it selected and no other
    selector.setValue(2);
    engine.inputButton(0, Gamepad.Button.A, true);
    lx.engine.run();
    assertEquals(0, pattern.reader.pressed);
    assertEquals(1, loopTask.pressed);
    engine.inputButton(1, Gamepad.Button.A, true);
    lx.engine.run();
    assertEquals(1, pattern.reader.pressed);
    assertEquals(1, loopTask.pressed);

    // A selector that no component owns cannot find the engine
    assertThrows(IllegalStateException.class, () -> {
      new GamepadSelector("Loose").getGamepad();
    });
  }

  @Test
  void deadzoneShapesSticksAndTriggers() {
    final Gamepad gamepad = engine.getGamepad(0);
    engine.deadzone.reset();
    assertEquals(0.1, engine.deadzone.getValue(), EPSILON);
    engine.deadzone.setValue(0.2);

    // Inside the deadzone a stick reads 0
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0.19f);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0f, engine.any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);

    // Outside it the rest of the travel starts from 0 and still ends at 1
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0.6f);
    assertEquals(0.5f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.5, gamepad.getAxis(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.5f, engine.any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, -0.6f);
    assertEquals(-0.5f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 1);
    assertEquals(1f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, -1);
    assertEquals(-1f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);

    // The deadzone is a circle: two axes that are each inside 0.2 are outside it together
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0.15f);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_Y, -0.15f);
    final float corner = (float) ((Math.hypot(0.15, 0.15) - 0.2) / 0.8 / Math.sqrt(2));
    assertTrue(corner > 0.01f);
    assertEquals(corner, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(-corner, gamepad.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);

    // The direction of the stick is kept
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0.3f);
    engine.inputAxis(0, Gamepad.Axis.LEFT_Y, 0.4f);
    assertEquals(0.225f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.3f, gamepad.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
    assertEquals(0.225f, engine.any.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(0.3f, engine.any.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);

    // The corner of a stick with a square range does not go past 1
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, -1);
    engine.inputAxis(0, Gamepad.Axis.LEFT_Y, 1);
    assertEquals(-1f, gamepad.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
    assertEquals(1f, gamepad.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);

    // Each stick has its own deadzone
    engine.inputAxis(0, Gamepad.Axis.RIGHT_X, 0.19f);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.RIGHT_X), EPSILON);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.RIGHT_Y), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_Y, 0.6f);
    assertTrue(gamepad.getAxisf(Gamepad.Axis.RIGHT_X) > 0.1f);
    assertTrue(gamepad.getAxisf(Gamepad.Axis.RIGHT_Y) > 0.4f);

    // A trigger has the same deadzone
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.2f);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.6f);
    assertEquals(0.5f, gamepad.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    assertEquals(0.5f, engine.any.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 1);
    assertEquals(1f, gamepad.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);

    // The deadzone stops at half the travel
    engine.deadzone.setValue(5);
    assertEquals(0.5, engine.deadzone.getValue(), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.75f);
    assertEquals(0.5f, gamepad.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
  }

  @Test
  void deadzoneChangeAppliesToTheInputAlreadyGiven() {
    final Gamepad gamepad = engine.getGamepad(0);
    final Gamepad[] both = { gamepad, engine.any };
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0.3f);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 0.3f);
    lx.engine.run();
    for (Gamepad read : both) {
      assertEquals(0.3f, read.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
      assertEquals(0.3f, read.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
      assertTrue(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
      assertTrue(read.wasPressed(Gamepad.Button.RIGHT_TRIGGER));
    }

    // The trigger button stays down: 0.125 is under where it goes down and over where it comes up
    engine.deadzone.setValue(0.2);
    lx.engine.run();
    for (Gamepad read : both) {
      assertEquals(0.125f, read.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
      assertEquals(0.125f, read.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
      assertTrue(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
      assertFalse(read.wasReleased(Gamepad.Button.RIGHT_TRIGGER));
    }

    engine.deadzone.setValue(0.4);
    lx.engine.run();
    for (Gamepad read : both) {
      assertEquals(0f, read.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
      assertEquals(0f, read.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
      assertFalse(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
      assertTrue(read.wasReleased(Gamepad.Button.RIGHT_TRIGGER));
    }

    // What the device gave is not lost
    engine.deadzone.setValue(0);
    lx.engine.run();
    for (Gamepad read : both) {
      assertEquals(0.3f, read.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
      assertEquals(0.3f, read.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
      assertTrue(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
      assertTrue(read.wasPressed(Gamepad.Button.RIGHT_TRIGGER));
    }

    // A gamepad that went away leaves no input behind for the next one in its slot
    engine.inputDisconnected(0);
    engine.inputConnected(0, "Next Pad");
    engine.deadzone.setValue(0.1);
    engine.inputAxis(0, Gamepad.Axis.LEFT_Y, 0.55f);
    for (Gamepad read : both) {
      assertEquals(0f, read.getAxisf(Gamepad.Axis.LEFT_X), EPSILON);
      assertEquals(0.5f, read.getAxisf(Gamepad.Axis.LEFT_Y), EPSILON);
      assertEquals(0f, read.getAxisf(Gamepad.Axis.RIGHT_TRIGGER), EPSILON);
      assertFalse(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
    }
  }

  @Test
  void triggerIsAlsoAButton() {
    final Gamepad gamepad = engine.getGamepad(0);
    final Gamepad[] both = { gamepad, engine.any };
    final Gamepad.Button button = Gamepad.Button.LEFT_TRIGGER;

    // The two trigger buttons are marked, and no other button is
    for (Gamepad.Button other : Gamepad.Button.values()) {
      assertEquals((other == Gamepad.Button.LEFT_TRIGGER) || (other == Gamepad.Button.RIGHT_TRIGGER), other.isTriggerButton, other.name());
    }

    // Down above 0.25
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.25f);
    assertFalse(gamepad.isDown(button));
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.26f);
    lx.engine.run();
    for (Gamepad read : both) {
      assertTrue(read.isDown(button));
      assertTrue(read.wasPressed(button));
      assertFalse(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
    }

    // Up below 0.05, and not before
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.1f);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.05f);
    lx.engine.run();
    for (Gamepad read : both) {
      assertTrue(read.isDown(button));
      assertFalse(read.wasPressed(button));
      assertFalse(read.wasReleased(button));
    }
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.04f);
    lx.engine.run();
    for (Gamepad read : both) {
      assertFalse(read.isDown(button));
      assertTrue(read.wasReleased(button));
    }

    // Not down again until above 0.25
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.2f);
    lx.engine.run();
    assertFalse(gamepad.isDown(button));
    assertFalse(gamepad.wasPressed(button));

    // Any has the button down while a gamepad has it down, whatever its own trigger reads
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.5f);
    engine.inputAxis(1, Gamepad.Axis.LEFT_TRIGGER, 0.2f);
    assertTrue(engine.any.isDown(button));
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0);
    assertEquals(0.2f, engine.any.getAxisf(Gamepad.Axis.LEFT_TRIGGER), EPSILON);
    assertFalse(engine.any.isDown(button));

    // A trigger button is not input
    engine.inputButton(0, button, true);
    input.button(0, Gamepad.Button.RIGHT_TRIGGER, true);
    for (Gamepad read : both) {
      assertFalse(read.isDown(button));
      assertFalse(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
    }

    // A gamepad that goes away with a trigger pulled lets go of the button
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 1);
    lx.engine.run();
    assertTrue(gamepad.isDown(Gamepad.Button.RIGHT_TRIGGER));
    engine.inputDisconnected(0);
    lx.engine.run();
    for (Gamepad read : both) {
      assertFalse(read.isDown(Gamepad.Button.RIGHT_TRIGGER));
      assertTrue(read.wasReleased(Gamepad.Button.RIGHT_TRIGGER));
    }

    // With a deadzone the button follows the value after the deadzone: 0.39 reads 0.2375 and 0.41 reads 0.2625
    engine.deadzone.setValue(0.2);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 0.39f);
    assertFalse(gamepad.isDown(Gamepad.Button.RIGHT_TRIGGER));
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 0.41f);
    assertTrue(gamepad.isDown(Gamepad.Button.RIGHT_TRIGGER));
  }

  @Test
  void idleTimeCountsFromTheLastTouch() {
    final Gamepad gamepad = engine.getGamepad(0);
    final Gamepad second = engine.getGamepad(1);
    lx.engine.setFixedDeltaMs(100);

    // Not connected, and connected but not touched
    assertIdleMs(Double.POSITIVE_INFINITY, gamepad, engine.any);
    engine.inputConnected(0, "Test Pad");
    lx.engine.run();
    assertIdleMs(Double.POSITIVE_INFINITY, gamepad, engine.any);

    // A held button
    engine.inputButton(0, Gamepad.Button.A, true);
    lx.engine.run();
    lx.engine.run();
    assertIdleMs(0, gamepad, engine.any);

    // Let go, the frames count at their real length, whatever the speed of the engine
    engine.inputButton(0, Gamepad.Button.A, false);
    lx.engine.speed.setValue(0.5);
    lx.engine.run();
    assertIdleMs(100, gamepad, engine.any);
    lx.engine.run();
    lx.engine.run();
    assertIdleMs(300, gamepad, engine.any);

    // A tap that falls inside one frame
    engine.inputButton(0, Gamepad.Button.B, true);
    engine.inputButton(0, Gamepad.Button.B, false);
    lx.engine.run();
    assertIdleMs(0, gamepad, engine.any);
    lx.engine.run();
    assertIdleMs(100, gamepad, engine.any);

    // A stick outside the deadzone, for as long as it stays there
    engine.deadzone.setValue(0.2);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_X, 0.5f);
    lx.engine.run();
    lx.engine.run();
    assertIdleMs(0, gamepad, engine.any);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_X, 0.1f);
    lx.engine.run();
    lx.engine.run();
    assertIdleMs(200, gamepad, engine.any);

    // A trigger outside the deadzone, also when it is not pulled far enough to be a button
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.15f);
    lx.engine.run();
    assertIdleMs(300, gamepad, engine.any);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0.3f);
    lx.engine.run();
    assertFalse(gamepad.isDown(Gamepad.Button.LEFT_TRIGGER));
    assertIdleMs(0, gamepad, engine.any);
    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 0);
    lx.engine.run();
    assertIdleMs(100, gamepad, engine.any);

    // Any counts from the last touch of any gamepad
    engine.inputConnected(1, "Second");
    lx.engine.run();
    assertIdleMs(200, gamepad, engine.any);
    assertIdleMs(Double.POSITIVE_INFINITY, second);
    engine.inputButton(1, Gamepad.Button.A, true);
    lx.engine.run();
    assertIdleMs(300, gamepad);
    assertIdleMs(0, second, engine.any);
    engine.inputButton(1, Gamepad.Button.A, false);
    lx.engine.run();
    assertIdleMs(400, gamepad);
    assertIdleMs(100, second, engine.any);

    // A gamepad that goes away reads as never touched
    engine.inputDisconnected(0);
    assertIdleMs(Double.POSITIVE_INFINITY, gamepad);
    lx.engine.run();
    assertIdleMs(Double.POSITIVE_INFINITY, gamepad);
    assertIdleMs(200, second, engine.any);
    engine.inputDisconnected(1);
    assertIdleMs(Double.POSITIVE_INFINITY, gamepad, second, engine.any);
  }

  @Test
  void deadzoneIsSavedAndReset() {
    engine.deadzone.setValue(0.3);
    final JsonObject obj = new JsonObject();
    engine.save(lx, obj);
    engine.deadzone.setValue(0.05);
    engine.load(lx, obj);
    assertEquals(0.3, engine.deadzone.getValue(), EPSILON);

    // What a new project does, and a project saved without the gamepad engine
    LXSerializable.Utils.resetObject(lx, engine);
    assertEquals(0.1, engine.deadzone.getValue(), EPSILON);
  }

  @Test
  void modulatorOutputsFollowTheGamepad() {
    final GamepadModulator gamepadModulator = startGamepadModulator();
    assertTrue(lx.registry.modulators.contains(GamepadModulator.class));
    assertEquals("Gamepad", GamepadModulator.class.getAnnotation(LXModulator.Global.class).value());
    assertEquals("Gamepad", GamepadModulator.class.getAnnotation(LXModulator.Device.class).value());
    assertEquals("Gamepad", gamepadModulator.getLabel());
    assertEquals(GamepadSelector.ANY, gamepadModulator.gamepad.getValuei());

    // The modulator has no value of its own to map, its outputs are the sources
    assertFalse(gamepadModulator.isMappingSource());
    assertNull(gamepadModulator.getTriggerSource());
    assertTrue(LXOscComponent.class.isAssignableFrom(GamepadModulator.class));

    // One output for each axis and each button, at the path of the axis or button
    for (Gamepad.Axis axis : Gamepad.Axis.values()) {
      final BoundedParameter output = gamepadModulator.getAxisParameter(axis);
      assertSame(output, gamepadModulator.getParameter(axis.path), axis.name());
      assertEquals(axis.label, output.getLabel());
      assertEquals(axis.isTrigger ? 0 : -1, output.range.min, EPSILON, axis.name());
      assertEquals(1, output.range.max, EPSILON, axis.name());
      assertEquals(axis.isTrigger ? LXParameter.Polarity.UNIPOLAR : LXParameter.Polarity.BIPOLAR, output.getPolarity(), axis.name());
      assertTrue(gamepadModulator.isValidOscParameter(output), axis.name());
    }
    for (Gamepad.Button button : Gamepad.Button.values()) {
      final BooleanParameter output = gamepadModulator.getButtonParameter(button);
      assertSame(output, gamepadModulator.getParameter(button.path), button.name());
      assertEquals(button.label, output.getLabel());
      assertEquals(BooleanParameter.Mode.MOMENTARY, output.getMode(), button.name());
      assertTrue(gamepadModulator.isValidOscParameter(output), button.name());
    }
    assertSame(gamepadModulator.connected, gamepadModulator.getParameter("connected"));
    assertSame(gamepadModulator.inUse, gamepadModulator.getParameter("inUse"));
    assertEquals(Gamepad.Axis.values().length + Gamepad.Button.values().length + 2, outputs(gamepadModulator).size());
    assertNeutral(gamepadModulator);

    // Nothing changes until the modulator runs
    final float[] values = { 0.5f, -0.25f, -1, 0.75f, 0.2f, 1 };
    engine.inputConnected(0, "Test Pad");
    for (Gamepad.Axis axis : Gamepad.Axis.values()) {
      engine.inputAxis(0, axis, values[axis.ordinal()]);
    }
    assertNeutral(gamepadModulator);
    lx.engine.run();
    for (Gamepad.Axis axis : Gamepad.Axis.values()) {
      assertEquals(values[axis.ordinal()], gamepadModulator.getAxisParameter(axis).getValue(), EPSILON, axis.name());
    }
    assertEquals(0, gamepadModulator.getAxisParameter(Gamepad.Axis.RIGHT_X).getNormalized(), EPSILON);
    assertEquals(0.375, gamepadModulator.getAxisParameter(Gamepad.Axis.LEFT_Y).getNormalized(), EPSILON);
    assertTrue(gamepadModulator.connected.isOn());
    assertEquals("Test Pad", gamepadModulator.deviceName.getString());

    // A trigger is a button too: the right one is pulled far enough, the left one is not
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.RIGHT_TRIGGER).isOn());
    assertFalse(gamepadModulator.getButtonParameter(Gamepad.Button.LEFT_TRIGGER).isOn());
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 0);
    lx.engine.run();
    assertFalse(gamepadModulator.getButtonParameter(Gamepad.Button.RIGHT_TRIGGER).isOn());

    // Each button has its own output
    for (Gamepad.Button button : Gamepad.Button.values()) {
      if (!button.isTriggerButton) {
        engine.inputButton(0, button, true);
        lx.engine.run();
        for (Gamepad.Button other : Gamepad.Button.values()) {
          assertEquals(other == button, gamepadModulator.getButtonParameter(other).isOn(), button.name() + " " + other.name());
        }
        engine.inputButton(0, button, false);
        lx.engine.run();
        assertFalse(gamepadModulator.getButtonParameter(button).isOn(), button.name());
      }
    }

    // Any is the default, so a second gamepad is followed as well
    engine.inputConnected(1, "Second");
    engine.inputButton(1, Gamepad.Button.Y, true);
    lx.engine.run();
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.Y).isOn());
    assertEquals(0.5, gamepadModulator.getAxisParameter(Gamepad.Axis.LEFT_X).getValue(), EPSILON);
    assertEquals("Test Pad", gamepadModulator.deviceName.getString());

    // With a slot selected, that gamepad and no other
    gamepadModulator.gamepad.setValue(2);
    engine.inputAxis(1, Gamepad.Axis.LEFT_X, -0.5f);
    lx.engine.run();
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.Y).isOn());
    assertEquals(-0.5, gamepadModulator.getAxisParameter(Gamepad.Axis.LEFT_X).getValue(), EPSILON);
    assertEquals(0, gamepadModulator.getAxisParameter(Gamepad.Axis.RIGHT_Y).getValue(), EPSILON);
    assertEquals("Second", gamepadModulator.deviceName.getString());
    gamepadModulator.gamepad.setValue(3);
    lx.engine.run();
    assertNeutral(gamepadModulator);

    // A gamepad that goes away while held leaves nothing behind
    gamepadModulator.gamepad.setValue(2);
    lx.engine.run();
    assertTrue(gamepadModulator.connected.isOn());
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.Y).isOn());
    engine.inputDisconnected(1);
    lx.engine.run();
    assertNeutral(gamepadModulator);
  }

  @Test
  void modulatorOutputsAreMappingSources() throws Exception {
    final GamepadModulator gamepadModulator = startGamepadModulator();
    final BooleanParameter a = gamepadModulator.getButtonParameter(Gamepad.Button.A);
    final int[] toggles = { 0 };
    final LXParameterListener toggleListener = p -> {
      ++toggles[0];
    };
    pattern.toggle.addListener(toggleListener);
    lx.engine.modulation.addTrigger(new LXTriggerModulation(lx.engine.modulation, a, pattern.toggle));

    // A press fires the mapping once, however long the button is held
    engine.inputButton(0, Gamepad.Button.A, true);
    lx.engine.run();
    lx.engine.run();
    assertTrue(pattern.toggle.isOn());
    assertEquals(1, toggles[0]);
    engine.inputButton(0, Gamepad.Button.A, false);
    lx.engine.run();
    assertFalse(a.isOn());
    assertTrue(pattern.toggle.isOn());
    assertEquals(1, toggles[0]);

    // A tap that falls inside one frame fires it too: the output is on for that frame
    engine.inputButton(0, Gamepad.Button.A, true);
    engine.inputButton(0, Gamepad.Button.A, false);
    lx.engine.run();
    assertTrue(a.isOn());
    assertFalse(pattern.toggle.isOn());
    assertEquals(2, toggles[0]);
    lx.engine.run();
    assertFalse(a.isOn());
    assertEquals(2, toggles[0]);

    // Another button does not fire it
    engine.inputButton(0, Gamepad.Button.B, true);
    lx.engine.run();
    assertEquals(2, toggles[0]);

    // A stick is a bipolar source: it moves the target both ways from where it is set
    final LXCompoundModulation stick = new LXCompoundModulation(lx.engine.modulation, gamepadModulator.getAxisParameter(Gamepad.Axis.LEFT_X), pattern.level);
    stick.range.setValue(0.4);
    lx.engine.modulation.addModulation(stick);
    assertEquals(LXParameter.Polarity.BIPOLAR, stick.getPolarity());
    assertEquals(0.5, pattern.level.getValue(), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 1);
    lx.engine.run();
    assertEquals(0.9, pattern.level.getValue(), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, -0.5f);
    lx.engine.run();
    assertEquals(0.3, pattern.level.getValue(), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.LEFT_X, 0);
    lx.engine.run();
    assertEquals(0.5, pattern.level.getValue(), EPSILON);

    // A trigger is a unipolar source, and a button is a source that reads 0 or 1
    final LXCompoundModulation trigger = new LXCompoundModulation(lx.engine.modulation, gamepadModulator.getAxisParameter(Gamepad.Axis.RIGHT_TRIGGER), pattern.amount);
    trigger.range.setValue(0.5);
    lx.engine.modulation.addModulation(trigger);
    assertEquals(LXParameter.Polarity.UNIPOLAR, trigger.getPolarity());
    final LXCompoundModulation button = new LXCompoundModulation(lx.engine.modulation, gamepadModulator.getButtonParameter(Gamepad.Button.X), pattern.amount);
    button.range.setValue(0.25);
    lx.engine.modulation.addModulation(button);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 0.5f);
    lx.engine.run();
    assertEquals(0.25, pattern.amount.getValue(), EPSILON);
    engine.inputButton(0, Gamepad.Button.X, true);
    lx.engine.run();
    assertEquals(0.5, pattern.amount.getValue(), EPSILON);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 0);
    engine.inputButton(0, Gamepad.Button.X, false);
    lx.engine.run();
    assertEquals(0, pattern.amount.getValue(), EPSILON);

    // Removing the modulator takes its mappings with it
    assertEquals(1, lx.engine.modulation.triggers.size());
    assertEquals(3, lx.engine.modulation.modulations.size());
    lx.engine.modulation.removeModulator(gamepadModulator);
    assertEquals(0, lx.engine.modulation.triggers.size());
    assertEquals(0, lx.engine.modulation.modulations.size());
    pattern.toggle.removeListener(toggleListener);
  }

  @Test
  void modulatorInUseFollowsTheTimeout() {
    final GamepadModulator gamepadModulator = startGamepadModulator();
    final BooleanParameter inUse = gamepadModulator.inUse;
    lx.engine.setFixedDeltaMs(100);
    assertEquals(10, gamepadModulator.timeoutSecs.getValue(), EPSILON);
    gamepadModulator.timeoutSecs.setValue(0.5);

    // Connected is not in use: nobody has touched it
    engine.inputConnected(0, "Test Pad");
    lx.engine.run();
    assertTrue(gamepadModulator.connected.isOn());
    assertFalse(inUse.isOn());

    // On while a button is held, for longer than the timeout
    engine.inputButton(0, Gamepad.Button.A, true);
    for (int i = 0; i < 8; ++i) {
      lx.engine.run();
      assertTrue(inUse.isOn());
    }

    // Off once the gamepad has been left alone for the timeout
    engine.inputButton(0, Gamepad.Button.A, false);
    for (int i = 0; i < 4; ++i) {
      lx.engine.run();
      assertTrue(inUse.isOn(), "idle " + engine.any.getIdleMs());
    }
    lx.engine.run();
    assertIdleMs(500, engine.any);
    assertFalse(inUse.isOn());

    // A longer timeout counts the time already passed
    gamepadModulator.timeoutSecs.setValue(1);
    for (int i = 0; i < 4; ++i) {
      lx.engine.run();
      assertTrue(inUse.isOn(), "idle " + engine.any.getIdleMs());
    }
    lx.engine.run();
    assertIdleMs(1000, engine.any);
    assertFalse(inUse.isOn());

    // A tap inside one frame and a stick held over both count as a touch
    engine.inputButton(0, Gamepad.Button.B, true);
    engine.inputButton(0, Gamepad.Button.B, false);
    lx.engine.run();
    assertTrue(inUse.isOn());
    for (int i = 0; i < 10; ++i) {
      lx.engine.run();
    }
    assertFalse(inUse.isOn());
    engine.inputAxis(0, Gamepad.Axis.RIGHT_Y, -1);
    for (int i = 0; i < 12; ++i) {
      lx.engine.run();
      assertTrue(inUse.isOn());
    }

    // It follows the selected gamepad, not any other
    gamepadModulator.gamepad.setValue(2);
    lx.engine.run();
    assertFalse(inUse.isOn());
    gamepadModulator.gamepad.setValue(GamepadSelector.ANY);
    lx.engine.run();
    assertTrue(inUse.isOn());

    // A gamepad that goes away is not in use
    engine.inputDisconnected(0);
    lx.engine.run();
    assertFalse(inUse.isOn());
    assertFalse(gamepadModulator.connected.isOn());

    // The timeout cannot be set to nothing
    gamepadModulator.timeoutSecs.setValue(0);
    assertEquals(0.1, gamepadModulator.timeoutSecs.getValue(), EPSILON);
  }

  @Test
  void modulatorOutputsAreNotSavedOrAutomated() {
    final GamepadModulator gamepadModulator = startGamepadModulator();
    final List<LXListenableNormalizedParameter> outputs = outputs(gamepadModulator);
    gamepadModulator.gamepad.setValue(3);
    gamepadModulator.timeoutSecs.setValue(42);
    engine.inputConnected(2, "Test Pad");
    engine.inputButton(2, Gamepad.Button.A, true);
    engine.inputAxis(2, Gamepad.Axis.LEFT_X, 0.5f);
    engine.inputAxis(2, Gamepad.Axis.LEFT_TRIGGER, 1);
    lx.engine.run();
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.A).isOn());
    assertTrue(gamepadModulator.inUse.isOn());

    // The project file has the two settings and no output
    final JsonObject obj = new JsonObject();
    gamepadModulator.save(lx, obj);
    final JsonObject parameters = obj.getAsJsonObject(LXComponent.KEY_PARAMETERS);
    assertEquals(3, parameters.get("gamepad").getAsInt());
    assertEquals(42, parameters.get("timeoutSecs").getAsDouble(), EPSILON);
    for (LXListenableNormalizedParameter output : outputs) {
      assertFalse(parameters.has(output.getPath()), output.getPath());
    }
    assertFalse(obj.toString().contains("Test Pad"));

    // A project file that does have them cannot set them
    gamepadModulator.stop();
    gamepadModulator.gamepad.setValue(GamepadSelector.ANY);
    gamepadModulator.timeoutSecs.setValue(5);
    for (LXListenableNormalizedParameter output : outputs) {
      parameters.addProperty(output.getPath(), 1);
    }
    gamepadModulator.load(lx, obj);
    assertEquals(3, gamepadModulator.gamepad.getValuei());
    assertEquals(42, gamepadModulator.timeoutSecs.getValue(), EPSILON);
    assertNeutral(gamepadModulator);

    // A snapshot takes the two settings and no output
    final LXGlobalSnapshot snapshot = lx.engine.snapshots.addSnapshot();
    final List<LXParameter> captured = new ArrayList<>();
    for (LXSnapshot.View view : snapshot.views) {
      if (view instanceof LXSnapshot.ParameterView parameterView) {
        captured.add(parameterView.parameter);
      }
    }
    lx.engine.snapshots.removeSnapshot(snapshot);
    assertTrue(captured.contains(gamepadModulator.gamepad));
    assertTrue(captured.contains(gamepadModulator.timeoutSecs));
    for (LXListenableNormalizedParameter output : outputs) {
      assertFalse(captured.contains(output), output.getPath());
    }

    // Clip automation is offered the two settings and no output
    assertTrue(gamepadModulator.isClipAutomationControl(gamepadModulator.gamepad));
    assertTrue(gamepadModulator.isClipAutomationControl(gamepadModulator.timeoutSecs));
    for (LXListenableNormalizedParameter output : outputs) {
      assertFalse(gamepadModulator.isClipAutomationControl(output), output.getPath());
    }
  }

  @Test
  void modulatorStoppedGoesNeutral() throws Exception {
    final GamepadModulator gamepadModulator = startGamepadModulator();
    final LXCompoundModulation stick = new LXCompoundModulation(lx.engine.modulation, gamepadModulator.getAxisParameter(Gamepad.Axis.LEFT_Y), pattern.level);
    stick.range.setValue(0.4);
    lx.engine.modulation.addModulation(stick);
    engine.inputConnected(0, "Test Pad");
    engine.inputButton(0, Gamepad.Button.A, true);
    engine.inputAxis(0, Gamepad.Axis.LEFT_Y, 1);
    engine.inputAxis(0, Gamepad.Axis.RIGHT_TRIGGER, 1);
    lx.engine.run();
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.A).isOn());
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.RIGHT_TRIGGER).isOn());
    assertTrue(gamepadModulator.connected.isOn());
    assertTrue(gamepadModulator.inUse.isOn());
    assertEquals(0.9, pattern.level.getValue(), EPSILON);

    // At once, and for as long as it is stopped, whatever the gamepad does
    gamepadModulator.stop();
    assertNeutral(gamepadModulator);
    assertEquals(0.5, pattern.level.getValue(), EPSILON);
    engine.inputButton(0, Gamepad.Button.B, true);
    lx.engine.run();
    lx.engine.run();
    assertNeutral(gamepadModulator);

    // Started again it picks up what the gamepad holds
    gamepadModulator.start();
    lx.engine.run();
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.A).isOn());
    assertTrue(gamepadModulator.getButtonParameter(Gamepad.Button.B).isOn());
    assertEquals(1, gamepadModulator.getAxisParameter(Gamepad.Axis.RIGHT_TRIGGER).getValue(), EPSILON);
    assertEquals("Test Pad", gamepadModulator.deviceName.getString());
    assertEquals(0.9, pattern.level.getValue(), EPSILON);
  }

  @Test
  void modulatorWorksInsideADevice() throws Exception {
    final GamepadModulator gamepadModulator = pattern.modulation.startModulator(new GamepadModulator());
    final LXCompoundModulation trigger = new LXCompoundModulation(pattern.modulation, gamepadModulator.getAxisParameter(Gamepad.Axis.LEFT_TRIGGER), pattern.amount);
    trigger.range.setValue(0.5);
    pattern.modulation.addModulation(trigger);
    pattern.modulation.addTrigger(new LXTriggerModulation(pattern.modulation, gamepadModulator.getButtonParameter(Gamepad.Button.START), pattern.toggle));

    engine.inputAxis(0, Gamepad.Axis.LEFT_TRIGGER, 1);
    engine.inputButton(0, Gamepad.Button.START, true);
    lx.engine.run();
    assertEquals(0.5, pattern.amount.getValue(), EPSILON);
    assertTrue(pattern.toggle.isOn());
    assertTrue(gamepadModulator.connected.isOn());
  }

  @Test
  void theInputOfTheEngineFeedsIt() {
    final Gamepad gamepad = engine.getGamepad(6);
    input.connected(6, "Input Pad");
    assertTrue(gamepad.isConnected());
    assertEquals("Input Pad", gamepad.getName());

    input.button(6, Gamepad.Button.Y, true);
    input.axis(6, Gamepad.Axis.RIGHT_X, -0.5f);
    assertTrue(gamepad.isDown(Gamepad.Button.Y));
    assertEquals(-0.5f, gamepad.getAxisf(Gamepad.Axis.RIGHT_X), EPSILON);
    lx.engine.run();
    assertTrue(gamepad.wasPressed(Gamepad.Button.Y));

    input.button(6, Gamepad.Button.Y, false);
    assertFalse(gamepad.isDown(Gamepad.Button.Y));

    input.disconnected(6);
    assertFalse(gamepad.isConnected());
    assertEquals(0f, gamepad.getAxisf(Gamepad.Axis.RIGHT_X), EPSILON);

    // Bad input is ignored here too
    assertDoesNotThrow(() -> {
      input.connected(-1, "Nowhere");
      input.button(LXGamepadEngine.NUM_GAMEPADS, Gamepad.Button.A, true);
      input.button(0, null, true);
      input.axis(0, null, 1);
      input.axis(0, Gamepad.Axis.LEFT_X, Float.NaN);
      input.disconnected(-1);
    });
    assertFalse(engine.any.isConnected());
  }

  @Test
  void anInputOfNoEngineDoesNothing() {
    final LXGamepadEngine.Input stray = new LXGamepadEngine.Input();
    assertDoesNotThrow(() -> {
      stray.connected(0, "Stray");
      stray.button(0, Gamepad.Button.A, true);
      stray.axis(0, Gamepad.Axis.LEFT_X, 1);
      stray.disconnected(0);
    });
    assertFalse(engine.getGamepad(0).isConnected());
    assertFalse(engine.any.isConnected());
    lx.engine.run();
    assertReaders(1, 0, 0);
  }

  @Test
  void inputIsNotPublic() throws Exception {
    int inputMethods = 0;
    for (Method method : LXGamepadEngine.class.getDeclaredMethods()) {
      if (method.getName().startsWith("input")) {
        ++inputMethods;
        assertEquals(0, method.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED | Modifier.PRIVATE), method.getName() + " is package-scope");
      }
    }
    assertEquals(4, inputMethods);
    assertTrue(Modifier.isProtected(LX.class.getDeclaredField("gamepadInput").getModifiers()));
  }

}
