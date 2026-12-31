#include "SimpleConnection/SimpleConnection.h"
#include "reactor-uc/schedulers/static/scheduler.h"

static Reactor_SimpleConnection main_reactor;
static StaticScheduler scheduler;
static Environment env;
Environment* _lf_environment = &env;

static void schedule_delayed_value(void* connection) {
  Trigger* trigger = connection;
  trigger->cleanup(trigger);
  trigger->is_registered_for_cleanup = false;
}

static void prepare_delayed_value(void* trigger_buffer) {
  TriggerBuffer* pending = trigger_buffer;
  validate(cb_peek(&pending->buffer) != NULL);
  cb_pop_front(&pending->buffer, &pending->staged_event);
  pending->trigger->prepare(pending->trigger, &pending->staged_event);
}

int main(void) {
  StaticScheduler_ctor(&scheduler, &env, SEC(2), false);
  Environment_ctor(&env, &main_reactor.super, &scheduler.super, true);
  Reactor_SimpleConnection_ctor(&main_reactor, NULL, &env);
  env.assemble(&env);

  Reactor_Source* source = &main_reactor.source[0];
  Reactor_Sink* sink = &main_reactor.sink[0];
  ReactorTagPair reactor_tags[] = {
      {&source->super, {0, 0}},
      {&sink->super, {SEC(2), 0}},
  };
  TriggerBuffer pending = {.trigger = (Trigger*)&main_reactor.conn_source_out_0[0][0]};
  cb_init(&pending.buffer, 1, sizeof(Event));

  const inst_t instructions[] = {
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)source->reaction0.super.body,
       .op2.reg = (reg_t*)&source->reaction0.super,
       .op3.reg = (reg_t*)&source->super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)source->reaction1.super.body,
       .op2.reg = (reg_t*)&source->reaction1.super,
       .op3.reg = (reg_t*)&source->super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)schedule_delayed_value,
       .op2.reg = (reg_t*)pending.trigger,
       .op3.reg = (reg_t*)&source->super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)prepare_delayed_value,
       .op2.reg = (reg_t*)&pending,
       .op3.reg = (reg_t*)&sink->super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)sink->reaction0.super.body,
       .op2.reg = (reg_t*)&sink->reaction0.super,
       .op3.reg = (reg_t*)&sink->super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)sink->reaction1.super.body,
       .op2.reg = (reg_t*)&sink->reaction1.super,
       .op3.reg = (reg_t*)&sink->super},
      {.func = execute_inst_STP, .opcode = STP},
  };
  scheduler.static_schedule = instructions;
  scheduler.reactor_tags = reactor_tags;
  scheduler.reactor_tags_size = sizeof(reactor_tags) / sizeof(reactor_tags[0]);
  scheduler.trigger_buffers = &pending;
  scheduler.trigger_buffers_size = 1;
  env.start(&env);
  validate(sink->last_received == -1);
  cb_free(&pending.buffer);
  Environment_free(&env);
  return 0;
}
