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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;

import heronarts.lx.LX;
import heronarts.lx.LXSerializable;
import heronarts.lx.mixer.LXChannel;
import heronarts.lx.modulator.LXModulator;
import heronarts.lx.pattern.LXPattern;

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

    private final Reader reader = new Reader();

    public ReaderPattern(LX lx) {
      super(lx);
      addParameter("gamepad", this.gamepad);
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
