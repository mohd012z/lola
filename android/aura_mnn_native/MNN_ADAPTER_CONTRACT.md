# AURA ↔ MNN Diffusion Adapter Contract

Verified against audited MNN 3.6.1 commit `d407447ed56c4121a11ccbd266dc184ca1ead0c2`.

## Integration layer
AURA integrates with `MNN::DIFFUSION::Diffusion`, not the MNN Android app's `mls::DiffusionSession` wrapper. The app wrapper hard-codes `STABLE_DIFFUSION_1_5` and `MNN_FORWARD_OPENCL`; using it would incorrectly move backend policy out of AURA.

The verified factory shape is:

`Diffusion::createDiffusion(resource_root, model_type, backend_type, memory_mode)`

For phase 1:
- model type: `STABLE_DIFFUSION_1_5`
- backend: CPU only for the first correctness qualification
- OpenCL: separately enabled only after CPU artifact validation and benchmark evidence
- memory mode: explicit AURA policy mapping 0=saving, 1=fast, 2=balanced

## Generation contract
The verified simple SD1.5 API is:

`run(prompt, image_path, iter_num, random_seed, progress_callback)`

It does not accept width/height. Therefore phase 1 rejects dimensions other than the qualified 512×512 baseline with `AURA_MNN_ERR_UNSUPPORTED_DIMENSIONS`; it must not silently resize or claim arbitrary native generation dimensions.

The generalized MNN generation overload exposes width/height but also requires embeddings/mode/CFG inputs. That is a later capability gate, not a drop-in replacement for the simple SD1.5 path.

## Lifecycle
AURA remains owner of context identity and lifecycle:

`CREATE -> LOAD -> READY -> RUNNING -> READY -> DESTROYED`

The implementation must use an internal handle registry rather than expose raw C++ pointers as public handles.

## Cancellation
The verified API exposes a progress callback but does not establish a hard native interruption primitive. `aura_mnn_cancel` therefore means cancellation requested: the result must not be promoted or qualified after cancellation. Hard mid-kernel interruption remains unproven until separately demonstrated.

## Authority boundary
MNN `load()` or `run()` success is engine evidence only. A generated file must still pass AURA's existing artifact validator, hashing, Manifest V2 evidence and qualification before production routing.
