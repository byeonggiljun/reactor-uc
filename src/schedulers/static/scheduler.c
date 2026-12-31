//
// Created by tanneberger on 11/16/24.
//

#include "reactor-uc/environment.h"
#include "reactor-uc/logging.h"
#include "reactor-uc/schedulers/static/scheduler.h"

static tag_t StaticScheduler_current_tag(Scheduler* scheduler) {
  StaticScheduler* self = (StaticScheduler*)scheduler;
  LF_INFO(SCHED, "current_tag requested");
  if (scheduler->running) {
    const inst_t* inst = &self->static_schedule[self->state.pc];
    if (inst->opcode == EXE && inst->op3.reg != NULL) {
      const Reactor* reactor = (const Reactor*)inst->op3.reg;
      for (size_t i = 0; i < self->reactor_tags_size; i++) {
        if (self->reactor_tags[i].reactor == reactor) {
          return self->reactor_tags[i].tag;
        }
      }
    }
  }
  throw("No reactor tag found.");
}

static void StaticScheduler_run(Scheduler* scheduler) {
  StaticScheduler* self = (StaticScheduler*)scheduler;
  scheduler->running = true;
  LF_INFO(SCHED, "Scheduler starting at " PRINTF_TIME, self->state.start_time);

  Reaction* returned_reaction = NULL;
  bool stop = false;
  size_t* pc = &self->state.pc;
  while (!stop) {
    const inst_t* inst = &self->static_schedule[*pc];
    if (inst->opcode == EXE && inst->op3.reg != NULL) {
      scheduler->intended_tag = StaticScheduler_current_tag(scheduler);
    }
    inst->func(self->env->platform, 1, inst->op1, inst->op2, inst->op3, inst->debug, pc, &returned_reaction, &stop);
  }
  scheduler->running = false;
}

static void StaticScheduler_do_shutdown(Scheduler* scheduler, tag_t tag) {
  (void)scheduler;
  LF_INFO(SCHED, "Scheduler terminating at tag " PRINTF_TAG, tag);
}

static lf_ret_t StaticScheduler_schedule_at(Scheduler* scheduler, Event* event) {
  StaticScheduler* self = (StaticScheduler*)scheduler;
  LF_INFO(SCHED, "schedule_at called");
  for (size_t i = 0; i < self->trigger_buffers_size; i++) {
    TriggerBuffer* entry = &self->trigger_buffers[i];
    if (entry->trigger == event->trigger) {
      cb_push_back(&entry->buffer, event);
      LF_DEBUG(SCHED, "Insert event into buffer %zu (%p) with payload %p @ " PRINTF_TIME
                     ". Buffered events: %zu. TriggerBuffer* %p",
               i, (void*)&entry->buffer, event->super.payload, event->super.tag.time, entry->buffer.count,
               (void*)entry);
    }
  }
  return LF_OK;
}

static void StaticScheduler_set_and_schedule_start_tag(Scheduler* scheduler, instant_t start_time) {
  StaticScheduler* self = (StaticScheduler*)scheduler;
  scheduler->start_time = start_time;
  scheduler->intended_tag = (tag_t){.time = start_time, .microstep = 0};
  self->state.start_time = start_time;
  for (size_t i = 0; i < self->reactor_tags_size; i++) {
    self->reactor_tags[i].tag.time += start_time;
  }
  LF_INFO(SCHED, "set_and_schedule_start_tag called");
}

static void StaticScheduler_register_for_cleanup(Scheduler* scheduler, Trigger* trigger) {
  (void)scheduler;
  trigger->is_registered_for_cleanup = true;
  LF_INFO(SCHED, "Registering trigger %p for cleanup", (void*)trigger);
}

static lf_ret_t StaticScheduler_add_to_reaction_queue(Scheduler* scheduler, Reaction* reaction) {
  (void)scheduler;
  (void)reaction;
  LF_INFO(SCHED, "add_to_reaction_queue requested");
  return LF_OK;
}

static void StaticScheduler_prepare_timestep(Scheduler* scheduler, tag_t tag) {
  (void)scheduler;
  (void)tag;
}

static void StaticScheduler_request_shutdown(Scheduler* scheduler, tag_t tag, bool overwrite) {
  (void)scheduler;
  (void)tag;
  (void)overwrite;
  LF_INFO(SCHED, "Shutdown requested");
}

static lf_ret_t StaticScheduler_cancel_event(Scheduler* scheduler, Trigger* trigger, instant_t time) {
  (void)scheduler;
  (void)trigger;
  (void)time;
  return LF_EVENT_NOT_FOUND;
}

static lf_ret_t StaticScheduler_replace_event_payload(Scheduler* scheduler, Trigger* trigger, instant_t time,
                                                      const void* value) {
  (void)value;
  return StaticScheduler_cancel_event(scheduler, trigger, time);
}

void StaticScheduler_ctor(StaticScheduler* self, Environment* env, interval_t duration, bool keep_alive) {
  printf("scheduler pointer: %p", (void*)self);
  *self = (StaticScheduler){
      .super = {
          .start_time = NEVER,
          .duration = duration,
          .keep_alive = keep_alive,
          .intended_tag = NEVER_TAG,
          .run = StaticScheduler_run,
          .do_shutdown = StaticScheduler_do_shutdown,
          .schedule_at = StaticScheduler_schedule_at,
          .register_for_cleanup = StaticScheduler_register_for_cleanup,
          .request_shutdown = StaticScheduler_request_shutdown,
          .set_and_schedule_start_tag = StaticScheduler_set_and_schedule_start_tag,
          .current_tag = StaticScheduler_current_tag,
          .add_to_reaction_queue = StaticScheduler_add_to_reaction_queue,
          .prepare_timestep = StaticScheduler_prepare_timestep,
          .cancel_event = StaticScheduler_cancel_event,
          .replace_event_payload = StaticScheduler_replace_event_payload,
      },
      .env = env,
      .state = {.timeout = FOREVER, .num_progress_index = 1, .one = 1},
  };
}
