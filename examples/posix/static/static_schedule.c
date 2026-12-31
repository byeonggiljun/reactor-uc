#include "Connections.h"
#include "reactor-uc/schedulers/static/scheduler.h"
#include "reactor-uc/schedulers/static/instructions.h"

Reactor_Connections main_reactor;
Environment env;
static StaticScheduler scheduler;
Environment* _lf_environment = &env;
void lf_exit(void) { Environment_free(&env); }
void lf_start() {
  StaticScheduler_ctor(&scheduler, &env, NEVER, false);
  Environment_ctor(&env, &main_reactor.super, &scheduler.super, false);
  Reactor_Connections_ctor(&main_reactor, NULL, &env);
  env.assemble(&env);
}
void lf_execute() {
  env.start(&env);
  lf_exit();
}

int main() {
  lf_start();
  StaticSchedulerState* state = &((StaticScheduler*)_lf_environment->scheduler)->state;
  ReactorTagPair reactor_tags[2] = {{&main_reactor.super, {0, 0}}, {&main_reactor.r1[0].super, {42, 0}}};
  inst_t schedule_0[] = {
      {.func = execute_inst_ADDI,
       .opcode = ADDI,
       .op1.reg = (reg_t*)&(state->timeout),
       .op2.reg = (reg_t*)&(state->start_time),
       .op3.reg = (reg_t*)&main_reactor.r1[0].super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)(main_reactor.r1[0].reaction0.super.body),
       .op2.reg = (reg_t*)&(main_reactor.r1[0].reaction0.super),
       .op3.reg = (reg_t*)&main_reactor.r1[0].super},
      {.func = execute_inst_EXE,
       .opcode = EXE,
       .op1.reg = (reg_t*)(main_reactor.r1[0].reaction1.super.body),
       .op2.reg = (reg_t*)&(main_reactor.r1[0].reaction1.super),
       .op3.reg = (reg_t*)&main_reactor.r1[0].super},
      {.func = execute_inst_STP, .opcode = STP},
  };
  ((StaticScheduler*)_lf_environment->scheduler)->static_schedule = schedule_0;
  ((StaticScheduler*)_lf_environment->scheduler)->reactor_tags = reactor_tags;
  ((StaticScheduler*)_lf_environment->scheduler)->reactor_tags_size = 2;
  lf_execute();
}
