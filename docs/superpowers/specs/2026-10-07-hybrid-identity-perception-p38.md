# P38 Hybrid Identity Perception

## Goal

Add local-first face and voice identity perception to LOLA without creating a
second capability registry, without requiring a paid model pack, and without
misrepresenting low-assurance fallback descriptors as secure authentication.

## Architecture

`Android sensor adapter -> face/audio sample -> HybridBackend -> embedding -> local prototype memory -> confusion-aware fusion -> canonical LOLA capability`

The canonical Python capability id is:

`perception.identity.evaluate`

It registers through `lola_v3_capability.CapabilityRegistry` and defaults to
`CONTRACT_ONLY`. Runtime adapters must not promote it to `VERIFIED` until
there is real execution evidence.

## Backend modes

- `INTERNAL_ONLY`: no external biometric weights required.
- `HYBRID_AUTO`: use an allowed preferred model when available; otherwise fall
  back to LOLA's internal descriptor.
- `MODEL_ONLY`: require the selected external model. Missing or disallowed
  models fail closed.

Commercial/proprietary model use is opt-in. `INTERNAL` and `PERMISSIVE`
backends are allowed by default; `COMMERCIAL` requires an explicit
`ModelLicensePolicy(allowCommercial = true)`; `UNSPECIFIED` is rejected.

## Internal capability

### Face

`lola-builtin-face-gridgrad-v1` is a 128-dimensional weight-free descriptor:

1. RGB to luminance.
2. Global brightness/contrast normalization.
3. 8x8 regional intensity means.
4. 8x8 regional gradient-energy means.
5. L2 normalization.

This is for offline/basic recognition, candidate narrowing and bootstrapping.
It is not claimed to have ArcFace/SFace-class accuracy.

### Voice

`lola-builtin-voice-dsp-v1` is a 64-dimensional weight-free descriptor:

- 32 logarithmic spectral probes.
- 16 segment RMS values.
- 8 zero-crossing-rate values.
- 8 autocorrelation/pitch-structure probes.
- L2 normalization.

It is for offline/basic speaker matching and candidate narrowing, not
high-assurance speaker authentication.

## Security profiles

### FAST

Face identity may operate with the internal descriptor after deployment-specific
identity threshold validation. It is the only profile that can function without
PAD evidence.

### BALANCED

Requires:

- calibrated identity thresholds;
- explicit PAD availability;
- calibrated PAD.

### SECURE

Adds:

- voice;
- calibrated thermal consistency;
- synchronized sensor evidence.

### MAX_SECURITY

Adds calibrated depth evidence.

Thermal, motion and A/V synchronization are auxiliary physical evidence. They do
not silently count as a calibrated PAD result.

## Fail-closed rules

- High face similarity cannot override high spoof risk.
- Missing PAD/calibration produces `SENSOR_FAIL`, not a weak success.
- Model-specific calibration cannot be reused across a different model id.
- Two near-identical candidates with insufficient score margin return
  `UNCERTAIN`; LOLA does not guess.
- Verification never auto-enrolls or mutates canonical templates.

## Privacy boundary

P38 stores only local prototype embeddings in this first slice. Raw camera/audio
capture, encrypted persistent template storage, user consent UI, thermal/depth
adapters and hardware calibration remain platform integration tasks. Those
features must preserve the same fail-closed policy.

## P38 evidence

The Android unit tests falsify:

- unstable internal descriptors;
- missing internal fallback;
- silent commercial-model use;
- BALANCED verification without calibrated PAD;
- strong-identity override of spoof risk;
- forced choice between identical candidates.

The Python tests prove the capability remains `CONTRACT_ONLY` by default and
requires explicit camera/microphone permissions once a provider is promoted to
`VERIFIED`.
