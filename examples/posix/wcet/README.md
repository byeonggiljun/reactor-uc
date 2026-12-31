# Static scheduler WCET with LLVMTA

[StaticWcet.ulf](src/StaticWcet.ulf) initializes a counter at startup and updates
it on a 1 ms timer. The uLF compiler generates a static PretVM schedule. This
example measures the two reaction bodies, a generated schedule helper, and
selected PretVM handlers as separate LLVMTA entry points.

## Build and run the example

Initialize the runtime submodules with `git submodule update --init` from the
repository root if needed. Use JDK 17, a native C compiler, and CMake with
`--fresh` support on `PATH`.

From `examples/posix/wcet`, run these commands in Bash. If `ulfc` is already
on your `PATH`, you can use it in place of `lfcg`, the compiler alias set by
`env.bash`. The optional `--runtime-symlink` flag links the runtime from this
checkout. This avoids copying `external/llvmta` into the generated project
when LLVMTA lives there.

```bash
source ../../../env.bash
lfcg --runtime-symlink src/StaticWcet.ulf
./bin/StaticWcet
```

The compiler writes generated C to `src-gen/StaticWcet/` and CMake keeps its
build files in `src-gen/StaticWcet/build/`. To confirm the scheduler, check for
`SCHEDULER:STRING=STATIC` in `src-gen/StaticWcet/build/CMakeCache.txt`.

## Build RV32 LLVM bitcode

Continue in the same Bash shell from `examples/posix/wcet`.

Use a separate LLVMTA build with RV32 and LPsolve support and its matching
Clang 14.0.6, `llvm-link`, `opt`, and `llvm-extract`. The commands default to
`external/llvmta/build/bin`. If that checkout needs the extractor, run
`cmake --build external/llvmta/build --target llvm-extract`. Set `LLVMTA_BIN` to
the tool directory if you built LLVMTA elsewhere.

Set `RV32_SYSROOT` to the extracted `riscv32-buildroot-linux-gnu/sysroot`
directory from the Bootlin `riscv32-ilp32d--glibc--stable-2025.08-1` toolchain.
The sysroot supplies the target C headers. Compile for RV32IMAFD with the ILP32D
ABI and disable logging to keep logging calls out of the handler bounds.

```bash
set -euo pipefail
repo="$REACTOR_UC_PATH"
example="$PWD"
generated="$example/src-gen/StaticWcet"
llvm="$(cd "${LLVMTA_BIN:-$repo/external/llvmta/build/bin}" && pwd)"
analysis="$example/build/analysis"
ir="$analysis/ir"
test -r "${RV32_SYSROOT:?Set RV32_SYSROOT to the extracted sysroot}/usr/include/stdio.h"
mkdir -p "$ir"

flags=(
  --target=riscv32-unknown-linux-gnu --sysroot="$RV32_SYSROOT"
  -march=rv32imafd -mabi=ilp32d -O0 -Xclang -disable-O0-optnone
  -fno-jump-tables -emit-llvm -c
  -DPLATFORM_POSIX -DSCHEDULER_STATIC -DLF_LOG_LEVEL_ALL=LF_LOG_LEVEL_OFF
  -I"$repo/include" -I"$repo/external" -I"$generated"
)
"$llvm/clang" "${flags[@]}" "$generated/StaticWcet/Counter.c" -o "$ir/Counter.bc"
"$llvm/clang" "${flags[@]}" "$generated/StaticWcet/StaticWcet.c" -o "$ir/StaticWcet.bc"
"$llvm/clang" "${flags[@]}" "$generated/lf_start.c" -o "$ir/lf_start.bc"
"$llvm/clang" "${flags[@]}" "$repo/src/schedulers/static/instructions.c" -o "$ir/instructions.bc"
"$llvm/llvm-link" "$ir/Counter.bc" "$ir/StaticWcet.bc" "$ir/lf_start.bc" "$ir/instructions.bc" \
  -o "$ir/linked.bc"
"$llvm/opt" -mem2reg "$ir/linked.bc" -o "$ir/components.bc"
```

## Analyze one entry at a time

`llvm-extract` keeps each entry and its defined direct callees in a separate
module. This lets LLVMTA process the supported entries without encountering
indirect calls in unrelated functions. Keep the scheduler environment globals
referenced by the helper and jump handlers.

```bash
entries=(
  Reactor_Counter_Reaction_reaction0_body
  Reactor_Counter_Reaction_reaction1_body
  set_temp0_to_buffer_head_time
  execute_inst_{ADD,ADDI,BEQ,BGE,BLT,BNE,JAL,JALR,STP}
)
printf 'entry,wcet_cycles\n' > "$analysis/wcet.csv"
for entry in "${entries[@]}"; do
  run_dir="$analysis/$entry"
  mkdir -p "$run_dir"
  "$llvm/llvm-extract" --func="$entry" --recursive \
    --glob=_lf_environment --glob=lf_environment \
    "$ir/components.bc" -o "$run_dir/entry.bc"
  (
    cd "$run_dir"
    "$llvm/llvmta" -O0 -target-abi=ilp32d -mattr=+m,+a,+f,+d \
      --ta-muarch-type=inorder --ta-memory-type=separatecaches --ta-lpsolver=lpsolve \
      --ta-analysis-entry-point="$entry" entry.bc -o /dev/null > run.log 2>&1
  )
  cycles=$(awk '/Calculated Timing Bound:/ {print $NF}' "$run_dir/run.log")
  [[ $cycles =~ ^[0-9]+$ ]] || { echo "No finite bound for $entry" >&2; exit 1; }
  printf '%s,%s\n' "$entry" "$cycles" >> "$analysis/wcet.csv"
done
cat "$analysis/wcet.csv"
```

The CSV and per-entry logs are under `build/analysis`. The analysis uses LPsolve.
LLVMTA may also print a `gurobi_cl` diagnostic while probing Gurobi.

## Results

These bounds were reproduced on `static-merged-llvmta` using LLVMTA's in-order
RV32 model with separate caches. An end-to-end schedule bound would also need
to account for dispatch, waiting, and the number and order of executions.

| Entry | Cycles |
| --- | ---: |
| Startup reaction | 121 |
| Timer reaction | 222 |
| `set_temp0_to_buffer_head_time` | 188 |
| `ADD` | 416 |
| `ADDI` | 406 |
| `BEQ` | 611 |
| `BGE` | 574 |
| `BLT` | 578 |
| `BNE` | 506 |
| `JAL` | 442 |
| `JALR` | 500 |
| `STP` | 260 |

The table includes three additional runtime handlers, `BEQ`, `BLT`, and `BNE`.
The generated schedule uses `EXE` to call reactions and `DU` to wait on the
clock. This LLVMTA build rejects their indirect calls. The `WLT` and `WU`
handlers return infinite bounds because LLVMTA finds no loop bounds for them.
