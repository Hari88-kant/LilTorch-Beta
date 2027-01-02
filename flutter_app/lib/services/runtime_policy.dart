import '../models/app_models.dart';

class ExecutionPlan {
  const ExecutionPlan({
    required this.threads,
    required this.contextLength,
    required this.maxTokens,
    required this.requestMetal,
    required this.useMmap,
    required this.rationale,
  });

  final int threads;
  final int contextLength;
  final int maxTokens;
  final bool requestMetal;
  final bool useMmap;
  final String rationale;
}

class MemoryAdmissionResult {
  const MemoryAdmissionResult({required this.allowed, required this.reason});
  final bool allowed;
  final String reason;
}

class ValidationPrompt {
  const ValidationPrompt(this.question, this.expectedToken);
  final String question;
  final String expectedToken;
}

class RuntimePolicy {
  static const double warnBatteryTempC = 40.0;
  static const double pauseBatteryTempC = 42.0;
  static const int lowBatteryPercent = 15;
  static const int lowRamDeviceThresholdBytes = 4608 * 1024 * 1024; // ~4.5 GiB
  static const int lowFreeRamThresholdBytes = 2200 * 1024 * 1024; // ~2.15 GiB
  static const int minFreeStorageBufferBytes = 512 * 1024 * 1024;

  static const List<ValidationPrompt> correctnessPrompts = [
    ValidationPrompt('What is 17 plus 25?', '42'),
    ValidationPrompt('What is 12 multiplied by 9?', '108'),
    ValidationPrompt('What is the capital of India?', 'New Delhi'),
    ValidationPrompt(
      'Write a Python expression to reverse a string s.',
      's[::-1]',
    ),
    ValidationPrompt(
      'Explain how RAM and storage differ in four short sentences.',
      'RAM',
    ),
  ];

  /// Reference measurements collected in Termux on Realme GT 6T (RMX3853).
  /// Strictly labeled as Termux baselines, NOT guaranteed Flutter APK metrics.
  static const List<BenchmarkEntry> termuxReferenceBaselines = [
    BenchmarkEntry(
      id: 'ref_cpu_4t',
      label: 'CPU 4T (Termux Ref)',
      backend: 'CPU',
      decodeTokPerSec: 9.27,
      isReferenceTermux: true,
      notes: 'Realme GT 6T • Qwen2.5-3B Q4_0 • llama.cpp b13630',
    ),
    BenchmarkEntry(
      id: 'ref_ocl_full',
      label: 'OpenCL Full (Termux Ref)',
      backend: 'GPUOpenCL',
      decodeTokPerSec: 13.33,
      isReferenceTermux: true,
      notes: 'Adreno 732 full offload requested',
    ),
    BenchmarkEntry(
      id: 'ref_npu_low_bal',
      label: 'HTP0 low_balanced (Termux Ref)',
      backend: 'HTP0',
      decodeTokPerSec: 22.04,
      isReferenceTermux: true,
      notes: 'NHMX=0, FA=on, 2T, Poll=0',
    ),
    BenchmarkEntry(
      id: 'ref_npu_bal',
      label: 'HTP0 balanced (Termux Ref)',
      backend: 'HTP0',
      decodeTokPerSec: 24.25,
      isReferenceTermux: true,
      notes: 'NHMX=0, FA=on, 2T, Poll=0',
    ),
  ];

  static ExecutionPlan planExecution({
    required AppSettings settings,
    required Map<String, dynamic> capabilities,
    required Map<String, dynamic> telemetry,
  }) {
    final isIos = capabilities['platform'] == 'ios';
    final isSimulator = capabilities['isSimulator'] == true;
    final metalOk = capabilities['metalSupported'] == true;
    final thermalCode = (telemetry['thermalCode'] as num?)?.toInt() ?? 0;
    final batteryPct = (telemetry['batteryPercent'] as num?)?.toInt();
    final batteryTempC = (telemetry['batteryTempC'] as num?)?.toDouble();
    final isCharging = telemetry['isCharging'] == true;
    final cpuCores = (capabilities['cpuCores'] as num?)?.toInt() ?? 4;
    final totalRam = (telemetry['totalRamBytes'] as num?)?.toInt() ??
        (capabilities['totalRamBytes'] as num?)?.toInt() ??
        0;
    final availRam = (telemetry['availableRamBytes'] as num?)?.toInt() ??
        (capabilities['availableRamBytes'] as num?)?.toInt() ??
        0;

    final isLowRam = (totalRam > 0 && totalRam <= lowRamDeviceThresholdBytes) ||
        (availRam > 0 && availRam < lowFreeRamThresholdBytes);
    final thermallyLimited = settings.thermalGuardEnabled &&
        (thermalCode >= 2 ||
            (batteryTempC != null && batteryTempC >= warnBatteryTempC));
    final lowBattery = settings.thermalGuardEnabled &&
        !isCharging &&
        batteryPct != null &&
        batteryPct <= lowBatteryPercent;

    if (thermallyLimited || lowBattery) {
      return ExecutionPlan(
        threads: 2,
        contextLength: settings.contextLength.clamp(128, 1024),
        maxTokens: settings.maxTokens.clamp(64, 256),
        requestMetal: false,
        useMmap: settings.useMmap,
        rationale: thermallyLimited
            ? 'Throttled conservatively due to elevated OS thermal state / temperature.'
            : 'Throttled conservatively due to low battery ($batteryPct%, discharging).',
      );
    }

    final maxCtxForRam = isLowRam ? 1024 : 4096;

    return switch (settings.profile) {
      PerformanceProfile.efficiency => ExecutionPlan(
          threads: 2,
          contextLength: settings.contextLength.clamp(128, 1024),
          maxTokens: settings.maxTokens.clamp(64, 256),
          requestMetal:
              isIos && metalOk && !isSimulator && settings.requestMetalOnIos,
          useMmap: settings.useMmap,
          rationale: isLowRam
              ? 'Efficiency profile (low-RAM adaptive): 2 threads, context <= 1024.'
              : 'Efficiency profile: 2 CPU threads and capped context for battery/thermals.',
        ),
      PerformanceProfile.balanced => () {
          final threads = cpuCores <= 4 ? 2 : (cpuCores >= 7 ? 4 : 3);
          final ctxCap = isLowRam ? 1024 : 2048;
          return ExecutionPlan(
            threads: threads,
            contextLength: settings.contextLength.clamp(128, ctxCap),
            maxTokens: settings.maxTokens.clamp(64, isLowRam ? 256 : 512),
            requestMetal: isIos && metalOk && settings.requestMetalOnIos,
            useMmap: settings.useMmap,
            rationale:
                'Balanced profile ($cpuCores cores${isLowRam ? ", low-RAM cap" : ""}): '
                '$threads threads, ctx <= $ctxCap with OS thermal guardrails.',
          );
        }(),
      PerformanceProfile.performance => () {
          final threads = cpuCores >= 8 ? 6 : cpuCores.clamp(2, 4);
          return ExecutionPlan(
            threads: threads,
            contextLength: settings.contextLength.clamp(128, maxCtxForRam),
            maxTokens: settings.maxTokens.clamp(64, isLowRam ? 512 : 1024),
            requestMetal: isIos && metalOk && settings.requestMetalOnIos,
            useMmap: settings.useMmap,
            rationale:
                'Performance profile ($cpuCores cores${isLowRam ? ", low-RAM cap" : ""}): '
                '$threads threads (no burst/root overrides; OS thermal limits preserved).',
          );
        }(),
    };
  }

  static MemoryAdmissionResult checkMemoryAdmission({
    required int modelSizeBytes,
    required int availableRamBytes,
    required int contextLength,
  }) {
    // When RAM telemetry is unavailable (0), avoid falsely blocking.
    if (availableRamBytes <= 0) {
      return const MemoryAdmissionResult(
        allowed: true,
        reason: 'Available RAM probe unavailable; proceeding cautiously.',
      );
    }
    final kvEstimateBytes = contextLength * 256 * 1024; // ~256 KB/token budget
    final requiredBytes = (modelSizeBytes * 1.15).round() + kvEstimateBytes;
    if (availableRamBytes < requiredBytes) {
      return MemoryAdmissionResult(
        allowed: false,
        reason:
            'Insufficient free RAM (${formatBytes(availableRamBytes)} free, '
            'estimated ${formatBytes(requiredBytes)} needed for model + context $contextLength). '
            'Close background apps or reduce context length.',
      );
    }
    return MemoryAdmissionResult(
      allowed: true,
      reason:
          'RAM admission passed (${formatBytes(availableRamBytes)} free vs '
          '${formatBytes(requiredBytes)} estimated).',
    );
  }

  static bool shouldPauseForThermals({
    required AppSettings settings,
    required Map<String, dynamic> telemetry,
  }) {
    if (!settings.thermalGuardEnabled) return false;
    final thermalCode = (telemetry['thermalCode'] as num?)?.toInt() ?? 0;
    final tempC = (telemetry['batteryTempC'] as num?)?.toDouble();
    if (thermalCode >= 3) return true; // Critical / Severe+
    if (tempC != null && tempC >= pauseBatteryTempC) return true;
    return false;
  }

  static bool evaluateCorrectnessAnswer(
    ValidationPrompt prompt,
    String response,
  ) =>
      response.toLowerCase().contains(prompt.expectedToken.toLowerCase());
}
