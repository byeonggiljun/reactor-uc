package org.lflang.generator.uc

import java.nio.file.Path
import org.lflang.AttributeUtils
import org.lflang.TimeValue
import org.lflang.allActions
import org.lflang.allConnections
import org.lflang.allInputs
import org.lflang.allInstantiations
import org.lflang.allOutputs
import org.lflang.allReactions
import org.lflang.allTimers
import org.lflang.ast.ASTUtils
import org.lflang.isGeneric
import org.lflang.lf.BuiltinTrigger
import org.lflang.lf.BuiltinTriggerRef
import org.lflang.lf.Reactor
import org.lflang.lf.Time
import org.lflang.lf.VarRef
import org.lflang.reactor
import org.lflang.target.PlatformType

class UcPlatformGeneratorNonFederated(generator: UcGenerator, override val srcGenPath: Path) :
    UcPlatformGenerator(generator) {

  override val buildPath = srcGenPath.resolve("build")
  override val targetName = fileConfig.name

  override fun generatePlatformFiles() {
    val numEventsAndReactions = generator.totalNumEventsAndReactions(generator.mainDef.reactor)

    // Use factory to create the appropriate platform-specific generators
    val mainGenerator =
        UcGeneratorFactory.createMainGenerator(
            mainReactor,
            numEventsAndReactions.first,
            numEventsAndReactions.second,
            generator.fileConfig,
        )

    mainGenerator.staticSchedule = createStaticSchedule()

    val cmakeGenerator =
        UcGeneratorFactory.createCmakeGenerator(
            generator.mainDef,
            generator.fileConfig,
        )

    val makeGenerator = UcMakeGeneratorNonFederated(mainReactor, generator.fileConfig)

    super.doGeneratePlatformFiles(mainGenerator, cmakeGenerator, makeGenerator)
  }

  private fun createStaticSchedule(): UcScheduleGenerator? {
    val platform = AttributeUtils.getPlatform(mainReactor)
    if (platform != PlatformType.Platform.AUTO && platform != PlatformType.Platform.NATIVE) return null

    val children = mainReactor.allInstantiations.map { it.reactor }
    val reactors = listOf(mainReactor) + children
    val connections = mainReactor.allConnections
    // Static code generation currently supports one worker, scalar ports and top-level delayed
    // connections. Programs needing other features use the dynamic scheduler.
    if (mainReactor.allInstantiations.any { it.widthSpec != null } ||
        children.any { it.allInstantiations.isNotEmpty() || it.allConnections.isNotEmpty() } ||
        reactors.any { !supportsStaticSchedule(it) } ||
        connections.any { it.isPhysical || it.delay == null || it.leftPorts.size != 1 || it.rightPorts.size != 1 } ||
        connections.groupingBy { it.leftPorts.single().let { port -> port.container to port.variable } }
            .eachCount().values.any { it > 1 }) return null

    val timeout = AttributeUtils.findAttributeByName(mainReactor, "timeout")
        ?.attrParms?.firstOrNull()?.time?.let(ASTUtils::toTimeValue)
        ?.takeUnless { it == TimeValue.FOREVER || it == TimeValue.NEVER }
    val triggers = reactors.flatMap { it.allReactions }.flatMap { it.triggers }
    val timers = reactors.flatMap { it.allTimers }
    val shutdown = triggers.filterIsInstance<BuiltinTriggerRef>().any { it.type == BuiltinTrigger.SHUTDOWN }
    val startup = triggers.filterIsInstance<BuiltinTriggerRef>().any { it.type == BuiltinTrigger.STARTUP }
    if (AttributeUtils.getAttributeValue(mainReactor, "keepalive") == "true") return null
    if (timers.isEmpty()) {
      if (!startup || shutdown || timeout != null) return null
    } else {
      val timer = timers.singleOrNull() ?: return null
      val period = (timer.period as? Time)?.let(ASTUtils::toTimeValue)?.toNanoSeconds() ?: return null
      if (period <= 0 || timer.offset?.let(ASTUtils::isZero) == false ||
          (timeout != null && (timeout.toNanoSeconds() <= 0 || timeout.toNanoSeconds() % period != 0L)) ||
          (shutdown && timeout == null) ||
          connections.any {
            val delay = (it.delay as? Time)?.let(ASTUtils::toTimeValue)?.toNanoSeconds() ?: return@any true
            delay <= 0 || delay % period != 0L || (timeout != null && timeout.toNanoSeconds() <= delay)
          }) return null
    }
    val main = ASTUtils.createMainReactorInstance(generator.mainDef, reactors, generator.messageReporter)
        ?: return null
    return UcScheduleGenerator(
        fileConfig,
        timeout,
        AttributeUtils.getFastAttrValue(mainReactor),
        main,
        ASTUtils.allReactorInstances(main),
        ASTUtils.allReactionInstances(main),
        ASTUtils.allPortInstances(main),
        UcConnectionGenerator(mainReactor, null, emptyList()).getDelayedConnections(),
    )
  }

  private fun supportsStaticSchedule(reactor: Reactor): Boolean {
    if (reactor.isGeneric || reactor.superClasses.isNotEmpty() || reactor.allActions.isNotEmpty() ||
        reactor.modes.isNotEmpty() || reactor.watchdogs.isNotEmpty() ||
        (reactor.allInputs + reactor.allOutputs).any { it.widthSpec != null }) return false
    val reactions = reactor.allReactions
    if (reactions.any { reaction ->
          reaction.tardy != null || reaction.deadline != null ||
              (reaction.triggers.filterIsInstance<VarRef>() + reaction.sources + reaction.effects)
                  .any { it.container != null }
        }) return false
    val portTriggers = reactions.flatMap { it.triggers }.filterIsInstance<VarRef>()
    return portTriggers.groupingBy { it.container to it.variable }.eachCount().values.none { it > 1 }
  }

}
