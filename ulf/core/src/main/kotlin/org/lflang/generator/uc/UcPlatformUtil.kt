package org.lflang.generator.uc

import org.lflang.generator.PortInstance
import org.lflang.generator.ReactionInstance
import org.lflang.generator.ReactorInstance
import org.lflang.pretvm.InstructionGenerator
import org.lflang.pretvm.PlatformUtil
import org.lflang.pretvm.instruction.Instruction

/**
 * A utility class for generating strings for fields used in the static schedule on the reactor-uc platform.
 * The additional information required to generate the strings is passed into the parameters.
 */
class UcPlatformUtil(
    private val reactors: List<ReactorInstance>,
    private val connections: List<UcGroupedConnection>
) : PlatformUtil {

    override fun getReactorPointer(reactor: ReactorInstance): String =
        reactor.fullName.split('.').drop(1).joinToString(separator = "", prefix = "main_reactor") {
            ".${it}[0]"
        }

    override fun getReactorTimePointer(reactor: ReactorInstance): String =
        "&(reactor_tags[${reactors.indexOf(reactor)}].tag.time)"

    override fun getPortPointer(port: PortInstance): String =
        "&(${getReactorPointer(port.parent)}.${port.name}[0])"

    override fun getPortIsPresentFieldPointer(port: PortInstance): String =
        "&(${getReactorPointer(port.parent)}.${port.name}[0].super.super.is_present)"

    override fun getReactionFunctionPointer(reaction: ReactionInstance): String =
        "${getReactorPointer(reaction.parent)}.reaction${reaction.index}.super.body"

    override fun getReactionDeadlineHandlerFunctionPointer(reaction: ReactionInstance): String =
        "${getReactorPointer(reaction.parent)}.reaction${reaction.index}.super.deadline_violation_handler"

    override fun getReactionFunctionParameter1(reaction: ReactionInstance): String =
        "&(${getReactorPointer(reaction.parent)}.reaction${reaction.index})"

    override fun getReactionFunctionParameter2(reaction: ReactionInstance): String =
        "&(${getReactorPointer(reaction.parent)})"

    private fun findConnectionIndex(input: PortInstance): Int =
        connections.indexOfFirst { connection ->
            connection.channels.any { channel ->
                channel.dest.varRef.variable == input.definition &&
                    channel.dest.varRef.container == input.parent.definition
            }
        }

    fun hasDelayedConnection(input: PortInstance): Boolean = findConnectionIndex(input) >= 0

    private fun getConnectionIndex(input: PortInstance): Int =
        findConnectionIndex(input).also { check(it >= 0) { "No delayed connection to ${input.fullName}" } }

    override fun getPqueueHead(port: PortInstance): String =
        "&(trigger_buffers[${getConnectionIndex(port)}])"

    override fun getPqueueHeadTimePointer(port: PortInstance): String =
        "&((Event*)trigger_buffers[${getConnectionIndex(port)}].buffer.tail)->super.tag.time"

    override fun getConnectionPrepareFunction(output: PortInstance, input: PortInstance): String {
        return "prepare_connection_${output.getFullNameWithJoiner("_")}_${input.getFullNameWithJoiner("_")}"
    }

    override fun getConnectionPrepareFunctionArgument(output: PortInstance, input: PortInstance): String =
        getPqueueHead(input)

    override fun getConnectionCleanupFunction(output: PortInstance, input: PortInstance): String =
        "cleanup_connection_${output.getFullNameWithJoiner("_")}_${input.getFullNameWithJoiner("_")}"

    override fun getConnectionCleanupFunctionArgument(output: PortInstance, input: PortInstance): String =
        "&(main_reactor.${connections[getConnectionIndex(input)].getUniqueName()}[0][0])"

    override fun getConnectionCleanupFunctionArgument2(output: PortInstance, input: PortInstance): String =
        "&(${getReactorPointer(output.parent)})"

    /**
     * In reactor-uc, insert the prepare function (i.e., post-connection helper) at the head of the reaction invoking sequence.
     */
    override fun getIndexToInsertPrepareFunction(instructions: List<Instruction<*, *, *>>, reactionInvokingSequence: List<Instruction<*, *, *>>): Int {
        return InstructionGenerator.indexOfByReference(instructions, reactionInvokingSequence.get(0))
    }

    override fun getHelperFunctionSetTemp0ToBufferHeadTime(): String {
        return "set_temp0_to_buffer_head_time"
    }
}