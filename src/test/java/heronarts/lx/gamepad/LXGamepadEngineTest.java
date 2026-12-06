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

import heronarts.lx.LX;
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

    // One frame reports the releases of the disconnect, the next is clean
    lx.engine.run();
    lx.engine.run();
    pattern.reader.reset();
    modulator.reader.reset();
    loopTask.reset();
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
