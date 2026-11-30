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

package heronarts.lx;

import heronarts.lx.parameter.DiscreteParameter;
import heronarts.lx.parameter.EnumParameter;
import heronarts.lx.parameter.StringParameter;

/**
 * Base class for the engine implemented in LXWeb. Status parameters are read by the UI layer.
 */
public abstract class LXWebEngine extends LXComponent implements LXLoopTask {

  public enum IOState {
    STOPPED,
    BINDING,
    BOUND,
    UNKNOWN_HOST,
    SOCKET_ERROR
  }

  public final EnumParameter<IOState> state =
    new EnumParameter<>("Web Server State", IOState.STOPPED)
    .setMappable(false)
    .setDescription("The state of the web server");

  public final DiscreteParameter numClients =
    new DiscreteParameter("Web Clients", 0, Integer.MAX_VALUE)
    .setMappable(false)
    .setDescription("Number of web clients connected");

  public final StringParameter url =
    new StringParameter("Web Server URL", "")
    .setDescription("Address at which the web UI is served. Empty when the server is not running.");

  protected LXWebEngine(LX lx) {
    super(lx);
  }

}
