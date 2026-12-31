package org.lflang.generator.uc

import java.nio.file.Path
import org.lflang.AttributeUtils
import org.lflang.TimeValue
import org.lflang.ast.ASTUtils
import org.lflang.graph.InstantiationGraph
import org.lflang.reactor

class UcPlatformGeneratorNonFederated(
    generator: UcGenerator,
    override val srcGenPath: Path,
    private val delayedConnections: List<UcGroupedConnection>,
) : UcPlatformGenerator(generator) {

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
    val reactors = InstantiationGraph(fileConfig.resource, false).nodesInTopologicalOrder()
    val main = ASTUtils.createMainReactorInstance(generator.mainDef, reactors, generator.messageReporter)
        ?: return null
    val timeout = AttributeUtils.getAttributeTime(mainReactor, "timeout")
        ?.let(ASTUtils::toTimeValue)
        ?.takeUnless { it == TimeValue.FOREVER || it == TimeValue.NEVER }
    return UcScheduleGenerator(
        fileConfig,
        timeout,
        AttributeUtils.getFastAttrValue(mainReactor),
        main,
        ASTUtils.allReactorInstances(main),
        ASTUtils.allReactionInstances(main),
        ASTUtils.allPortInstances(main),
        delayedConnections,
    )
  }

}
