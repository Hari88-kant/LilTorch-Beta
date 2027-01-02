#import "LilTorchNativePlugin.h"
#import "LilTorchCore.h"
#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>
#import <Metal/Metal.h>
#import <PDFKit/PDFKit.h>
#import <Vision/Vision.h>
#import <PhotosUI/PhotosUI.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <os/proc.h>
#import <sys/sysctl.h>
#import <CommonCrypto/CommonDigest.h>
#include <vector>

static NSString *LTSanitizeFilename(NSString *raw) {
    NSString *name = raw.length > 0 ? raw : @"imported.bin";
    name = [name stringByReplacingOccurrencesOfString:@"\0" withString:@"_"];
    name = [name stringByReplacingOccurrencesOfString:@"\\" withString:@"/"];
    name = [name lastPathComponent];
    name = [name stringByReplacingOccurrencesOfString:@".." withString:@"_"];
    NSCharacterSet *invalid = [[NSCharacterSet characterSetWithCharactersInString:@"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-"] invertedSet];
    name = [[name componentsSeparatedByCharactersInSet:invalid] componentsJoinedByString:@"_"];
    name = [name stringByTrimmingCharactersInSet:[NSCharacterSet characterSetWithCharactersInString:@"._ "]];
    if (name.length == 0) return @"imported.bin";
    if (name.length > 120) return [name substringToIndex:120];
    return name;
}

static NSString *LTHwMachine(void) {
    size_t size = 0;
    sysctlbyname("hw.machine", NULL, &size, NULL, 0);
    if (size == 0) return @"Apple";
    std::vector<char> buf(size);
    if (sysctlbyname("hw.machine", buf.data(), &size, NULL, 0) != 0) return @"Apple";
    return [NSString stringWithUTF8String:buf.data()] ?: @"Apple";
}

@interface LilTorchNativePlugin () <UIDocumentPickerDelegate, PHPickerViewControllerDelegate>
@property (nonatomic, copy) FlutterResult pendingPickResult;
@property (nonatomic, strong) NSSet<NSString *> *pendingAllowedExt;
@property (nonatomic, assign) int64_t pendingMaxBytes;
@property (nonatomic, copy) NSString *pendingSubdir;
@end

@implementation LilTorchNativePlugin

+ (void)registerWithRegistrar:(NSObject<FlutterPluginRegistrar> *)registrar {
    FlutterMethodChannel *channel = [FlutterMethodChannel methodChannelWithName:@"dev.liltorch/runtime.v1"
                                                                binaryMessenger:registrar.messenger];
    LilTorchNativePlugin *instance = [[LilTorchNativePlugin alloc] init];
    [registrar addMethodCallDelegate:instance channel:channel];
}

+ (dispatch_queue_t)worker {
    static dispatch_queue_t q;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        q = dispatch_queue_create("dev.liltorch.runtime", DISPATCH_QUEUE_SERIAL);
    });
    return q;
}

- (instancetype)init {
    self = [super init];
    if (self) {
        [UIDevice currentDevice].batteryMonitoringEnabled = YES;
        [[NSNotificationCenter defaultCenter] addObserver:self
                                                 selector:@selector(handleMemoryWarning)
                                                     name:UIApplicationDidReceiveMemoryWarningNotification
                                                   object:nil];
        [[NSNotificationCenter defaultCenter] addObserver:self
                                                 selector:@selector(handleThermalChange)
                                                     name:NSProcessInfoThermalStateDidChangeNotification
                                                   object:nil];
    }
    return self;
}

- (void)dealloc {
    [[NSNotificationCenter defaultCenter] removeObserver:self];
}

- (void)handleMemoryWarning {
    lt_cancel();
    dispatch_async([LilTorchNativePlugin worker], ^{ lt_trim_memory(); });
}

- (void)handleThermalChange {
    NSProcessInfoThermalState st = [NSProcessInfo processInfo].thermalState;
    if (st == NSProcessInfoThermalStateCritical) {
        lt_cancel();
    }
}

- (void)detachFromEngineForRegistrar:(NSObject<FlutterPluginRegistrar> *)registrar {
    lt_cancel();
    dispatch_async([LilTorchNativePlugin worker], ^{ lt_unload(); });
}

- (UIViewController *)topViewController {
    UIWindow *window = nil;
    for (UIScene *scene in [UIApplication sharedApplication].connectedScenes) {
        if ([scene isKindOfClass:[UIWindowScene class]] && scene.activationState == UISceneActivationStateForegroundActive) {
            for (UIWindow *w in ((UIWindowScene *)scene).windows) {
                if (w.isKeyWindow) { window = w; break; }
            }
        }
    }
    UIViewController *vc = window.rootViewController;
    while (vc.presentedViewController) vc = vc.presentedViewController;
    return vc;
}

- (void)handleMethodCall:(FlutterMethodCall *)call result:(FlutterResult)result {
    if ([call.method isEqualToString:@"cancel"]) {
        lt_cancel();
        result(nil);
        return;
    }
    if ([call.method isEqualToString:@"pickFiles"]) {
        [self presentDocumentPicker:call result:result];
        return;
    }
    if ([call.method isEqualToString:@"pickImages"]) {
        [self presentImagePicker:call result:result];
        return;
    }

    dispatch_async([LilTorchNativePlugin worker], ^{
        @autoreleasepool {
            id value = nil;
            int rc = 0;
            NSDictionary *args = [call.arguments isKindOfClass:[NSDictionary class]] ? call.arguments : @{};
            if ([call.method isEqualToString:@"load"]) {
                NSString *path = args[@"path"];
                BOOL metal = [args[@"metal"] boolValue];
                NSNumber *mmapNum = args[@"useMmap"];
                int useMmap = mmapNum ? (mmapNum.boolValue ? 1 : 0) : 1;
                if (![path isKindOfClass:[NSString class]]) rc = -1;
                else {
                    rc = lt_load_ex(path.fileSystemRepresentation, metal ? 99 : 0, useMmap);
                    if (!rc) {
                        id<MTLDevice> dev = MTLCreateSystemDefaultDevice();
                        if (metal && dev) {
#if TARGET_OS_SIMULATOR
                            value = [NSString stringWithFormat:@"Metal requested (simulator host-backed: %@)", dev.name];
#else
                            value = [NSString stringWithFormat:@"Metal requested (%@)", dev.name];
#endif
                        } else {
                            value = @"CPU (Apple ARM64)";
                        }
                    }
                }
            } else if ([call.method isEqualToString:@"configure"]) {
                int ctxLen = args[@"contextLength"] ? [args[@"contextLength"] intValue] : 1024;
                int threads = args[@"threads"] ? [args[@"threads"] intValue] : 2;
                float temp = args[@"temperature"] ? [args[@"temperature"] floatValue] : 0.2f;
                float topP = args[@"topP"] ? [args[@"topP"] floatValue] : 0.9f;
                rc = lt_configure(ctxLen, threads, temp, topP);
            } else if ([call.method isEqualToString:@"begin"]) {
                NSArray *messages = args[@"messages"];
                if (![messages isKindOfClass:[NSArray class]] || messages.count < 1 || messages.count > 64) rc = -1;
                else {
                    std::vector<const char *> roles, texts;
                    for (NSDictionary *m in messages) {
                        if (![m isKindOfClass:[NSDictionary class]] ||
                            ![m[@"role"] isKindOfClass:[NSString class]] ||
                            ![m[@"content"] isKindOfClass:[NSString class]]) {
                            rc = -1;
                            break;
                        }
                        roles.push_back([m[@"role"] UTF8String]);
                        texts.push_back([m[@"content"] UTF8String]);
                    }
                    if (!rc) {
                        rc = lt_begin(roles.data(), texts.data(), (int)roles.size(), [args[@"maxTokens"] intValue]);
                    }
                }
            } else if ([call.method isEqualToString:@"next"]) {
                const char *p = nullptr;
                int n = lt_next(&p);
                if (n < 0) rc = -1;
                else if (n > 0) value = [FlutterStandardTypedData typedDataWithBytes:[NSData dataWithBytes:p length:(NSUInteger)n]];
            } else if ([call.method isEqualToString:@"getStats"]) {
                lt_stats s{};
                lt_get_stats(&s);
                value = @{
                    @"loadMs": @(s.load_ms),
                    @"prefillMs": @(s.prefill_ms),
                    @"decodeMs": @(s.decode_ms),
                    @"promptTokens": @(s.prompt_tokens),
                    @"generatedTokens": @(s.generated_tokens),
                    @"contextUsed": @(s.context_used),
                    @"contextLimit": @(s.context_limit),
                    @"modelLayers": @(s.model_layers),
                    @"modelSizeBytes": @(s.model_size_bytes),
                    @"gpuLayersRequested": @(s.gpu_layers_requested),
                    @"gpuOffloadSupported": @(s.gpu_offload_supported != 0),
                    @"kvReusedTokens": @(s.kv_reused_tokens),
                    @"ctxReused": @(s.ctx_reused != 0)
                };
            } else if ([call.method isEqualToString:@"getCapabilities"]) {
                value = [self probeCapabilities];
            } else if ([call.method isEqualToString:@"getTelemetry"]) {
                value = [self readTelemetry];
            } else if ([call.method isEqualToString:@"getDirectories"]) {
                NSString *docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, YES).firstObject ?: NSTemporaryDirectory();
                NSString *support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, YES).firstObject ?: docs;
                value = @{ @"documents": docs, @"cache": NSTemporaryDirectory(), @"support": support };
            } else if ([call.method isEqualToString:@"extractPdfText"]) {
                NSString *path = args[@"path"];
                value = [self extractPdfText:[path isKindOfClass:[NSString class]] ? path : @""];
            } else if ([call.method isEqualToString:@"recognizeImageText"]) {
                NSString *path = args[@"path"];
                value = [self recognizeImageText:[path isKindOfClass:[NSString class]] ? path : @""];
            } else if ([call.method isEqualToString:@"sha256File"]) {
                NSString *path = args[@"path"];
                if (![path isKindOfClass:[NSString class]]) rc = -1;
                else {
                    value = [self computeSha256:path];
                    if (!value) rc = -1;
                }
            } else if ([call.method isEqualToString:@"reset"]) {
                lt_reset();
            } else if ([call.method isEqualToString:@"trimMemory"]) {
                lt_trim_memory();
            } else if ([call.method isEqualToString:@"unload"]) {
                lt_unload();
            } else {
                value = FlutterMethodNotImplemented;
            }
            if (rc) {
                NSString *msg = [NSString stringWithUTF8String:lt_error()] ?: @"Native runtime error";
                value = [FlutterError errorWithCode:@"native_runtime" message:msg details:nil];
            }
            dispatch_async(dispatch_get_main_queue(), ^{ result(value); });
        }
    });
}

- (NSDictionary *)probeCapabilities {
    NSProcessInfo *pi = [NSProcessInfo processInfo];
    id<MTLDevice> mtl = MTLCreateSystemDefaultDevice();
    NSString *docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, YES).firstObject ?: NSTemporaryDirectory();
    NSDictionary *fsAttrs = [[NSFileManager defaultManager] attributesOfFileSystemForPath:docs error:nil];
    unsigned long long freeDisk = [fsAttrs[NSFileSystemFreeSize] unsignedLongLongValue];
    size_t availMem = os_proc_available_memory();
    return @{
        @"platform": @"ios",
        @"manufacturer": @"Apple",
        @"model": LTHwMachine(),
        @"socModel": LTHwMachine(),
        @"hardware": @"arm64",
        @"osVersion": [NSString stringWithFormat:@"iOS %@", [UIDevice currentDevice].systemVersion],
        @"cpuCores": @(pi.activeProcessorCount),
        @"abis": @[@"arm64"],
        @"cpuFlags": @"Apple Silicon ARM64 (Accelerate/BLAS + Metal when supported)",
        @"totalRamBytes": @(pi.physicalMemory),
        @"availableRamBytes": @(availMem),
        @"freeStorageBytes": @(freeDisk),
        @"isQualcomm": @NO,
        @"isMediaTek": @NO,
        @"metalSupported": @(mtl != nil),
        @"gpuBackendName": mtl ? [NSString stringWithFormat:@"Metal (%@)", mtl.name] : @"Unavailable",
        @"npuBackendName": @"Apple Neural Engine requires Core ML models (separate from GGUF/Metal)",
        @"openClLibPresent": @NO,
        @"hexagonFastRpcPresent": @NO,
        @"aneSupported": @NO,
        @"batteryTempAvailable": @NO,
#if TARGET_OS_SIMULATOR
        @"isSimulator": @YES,
#else
        @"isSimulator": @NO,
#endif
        @"ocrAvailable": @YES,
        @"pdfTextAvailable": @YES
    };
}

- (NSDictionary *)readTelemetry {
    NSProcessInfo *pi = [NSProcessInfo processInfo];
    NSInteger thermalCode = 0;
    NSString *thermalLabel = @"Nominal";
    switch (pi.thermalState) {
        case NSProcessInfoThermalStateNominal: thermalCode = 0; thermalLabel = @"Nominal"; break;
        case NSProcessInfoThermalStateFair: thermalCode = 1; thermalLabel = @"Fair"; break;
        case NSProcessInfoThermalStateSerious: thermalCode = 2; thermalLabel = @"Serious"; break;
        case NSProcessInfoThermalStateCritical: thermalCode = 3; thermalLabel = @"Critical"; break;
    }
    float lvl = [UIDevice currentDevice].batteryLevel;
    id batteryPct = lvl >= 0.0f ? @((int)lroundf(lvl * 100.0f)) : [NSNull null];
    UIDeviceBatteryState bState = [UIDevice currentDevice].batteryState;
    BOOL isCharging = (bState == UIDeviceBatteryStateCharging || bState == UIDeviceBatteryStateFull);
    return @{
        @"availableRamBytes": @(os_proc_available_memory()),
        @"totalRamBytes": @(pi.physicalMemory),
        @"lowMemory": @(os_proc_available_memory() < (512ULL * 1024ULL * 1024ULL)),
        @"thermalCode": @(thermalCode),
        @"thermalLabel": thermalLabel,
        @"batteryPercent": batteryPct,
        @"batteryTempC": [NSNull null],
        @"batteryTempAvailable": @NO,
        @"isCharging": @(isCharging)
    };
}

- (NSDictionary *)extractPdfText:(NSString *)path {
    NSURL *url = [NSURL fileURLWithPath:path];
    PDFDocument *doc = [[PDFDocument alloc] initWithURL:url];
    if (!doc) {
        return @{ @"supported": @YES, @"pages": @[], @"error": @"Could not open PDF document." };
    }
    if (doc.isLocked) {
        return @{ @"supported": @YES, @"pages": @[], @"error": @"Password-protected PDFs are not currently supported." };
    }
    NSUInteger count = MIN(doc.pageCount, (NSUInteger)200);
    NSMutableArray *pages = [NSMutableArray arrayWithCapacity:count];
    for (NSUInteger i = 0; i < count; i++) {
        PDFPage *page = [doc pageAtIndex:i];
        NSString *text = [[page string] stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]] ?: @"";
        BOOL scanned = text.length < 15;
        if (scanned && page) {
            // Render scanned page to image and run offline Apple Vision OCR.
            CGRect bounds = [page boundsForBox:kPDFDisplayBoxMediaBox];
            CGFloat scale = MIN(2.0, 1600.0 / MAX(1.0, MAX(bounds.size.width, bounds.size.height)));
            CGSize targetSize = CGSizeMake(MAX(1.0, bounds.size.width * scale), MAX(1.0, bounds.size.height * scale));
            UIGraphicsImageRenderer *renderer = [[UIGraphicsImageRenderer alloc] initWithSize:targetSize];
            UIImage *img = [renderer imageWithActions:^(UIGraphicsImageRendererContext *ctx) {
                [[UIColor whiteColor] set];
                [ctx fillRect:CGRectMake(0, 0, targetSize.width, targetSize.height)];
                CGContextTranslateCTM(ctx.CGContext, 0, targetSize.height);
                CGContextScaleCTM(ctx.CGContext, scale, -scale);
                [page drawWithBox:kPDFDisplayBoxMediaBox toContext:ctx.CGContext];
            }];
            if (img.CGImage) {
                NSDictionary *ocr = [self runVisionOcrOnCGImage:img.CGImage];
                NSString *ocrText = ocr[@"text"];
                if (ocrText.length > 0) text = ocrText;
            }
        }
        [pages addObject:@{ @"page": @(i + 1), @"text": text, @"isScanned": @(scanned) }];
    }
    return @{ @"supported": @YES, @"pages": pages, @"error": @"" };
}

- (NSDictionary *)runVisionOcrOnCGImage:(CGImageRef)cgImage {
    VNRecognizeTextRequest *req = [[VNRecognizeTextRequest alloc] init];
    req.recognitionLevel = VNRequestTextRecognitionLevelAccurate;
    req.usesLanguageCorrection = YES;
    NSError *err = nil;
    VNImageRequestHandler *handler = [[VNImageRequestHandler alloc] initWithCGImage:cgImage options:@{}];
    if (![handler performRequests:@[req] error:&err] || err) {
        return @{ @"available": @YES, @"isOcrBased": @YES, @"text": @"", @"blocks": @0, @"note": err.localizedDescription ?: @"OCR failed" };
    }
    NSMutableArray<NSString *> *lines = [NSMutableArray array];
    for (VNRecognizedTextObservation *obs in req.results) {
        VNRecognizedText *top = [obs topCandidates:1].firstObject;
        if (top.string.length > 0) [lines addObject:top.string];
    }
    return @{
        @"available": @YES,
        @"isOcrBased": @YES,
        @"text": [lines componentsJoinedByString:@"\n"],
        @"blocks": @(lines.count),
        @"note": @"OCR-based (text only) via Apple Vision VNRecognizeTextRequest."
    };
}

- (NSDictionary *)recognizeImageText:(NSString *)path {
    UIImage *img = [UIImage imageWithContentsOfFile:path];
    if (!img || !img.CGImage) {
        return @{ @"available": @YES, @"isOcrBased": @YES, @"text": @"", @"blocks": @0, @"note": @"Could not decode image." };
    }
    return [self runVisionOcrOnCGImage:img.CGImage];
}

- (void)presentDocumentPicker:(FlutterMethodCall *)call result:(FlutterResult)result {
    if (self.pendingPickResult) {
        result([FlutterError errorWithCode:@"picker_busy" message:@"A picker is already open." details:nil]);
        return;
    }
    UIViewController *top = [self topViewController];
    if (!top) {
        result([FlutterError errorWithCode:@"no_vc" message:@"No view controller available." details:nil]);
        return;
    }
    NSDictionary *args = [call.arguments isKindOfClass:[NSDictionary class]] ? call.arguments : @{};
    BOOL allowMultiple = [args[@"allowMultiple"] boolValue];
    NSArray *exts = args[@"allowedExtensions"];
    NSMutableSet *extSet = [NSMutableSet set];
    if ([exts isKindOfClass:[NSArray class]]) {
        for (NSString *e in exts) {
            if ([e isKindOfClass:[NSString class]]) [extSet addObject:e.lowercaseString];
        }
    }
    int maxMb = args[@"maxFileSizeMb"] ? [args[@"maxFileSizeMb"] intValue] : 4096;
    self.pendingPickResult = result;
    self.pendingAllowedExt = extSet;
    self.pendingMaxBytes = (int64_t)MAX(1, maxMb) * 1024LL * 1024LL;
    self.pendingSubdir = @"liltorch_imports";

    UIDocumentPickerViewController *picker = [[UIDocumentPickerViewController alloc] initForOpeningContentTypes:@[UTTypeItem] asCopy:NO];
    picker.allowsMultipleSelection = allowMultiple;
    picker.delegate = self;
    [top presentViewController:picker animated:YES completion:nil];
}

- (void)documentPickerWasCancelled:(UIDocumentPickerViewController *)controller {
    FlutterResult cb = self.pendingPickResult;
    self.pendingPickResult = nil;
    if (cb) cb(@[]);
}

- (void)documentPicker:(UIDocumentPickerViewController *)controller didPickDocumentsAtURLs:(NSArray<NSURL *> *)urls {
    FlutterResult cb = self.pendingPickResult;
    self.pendingPickResult = nil;
    if (!cb) return;
    NSSet<NSString *> *allowed = self.pendingAllowedExt;
    int64_t maxBytes = self.pendingMaxBytes;
    NSString *subdir = self.pendingSubdir;

    dispatch_async([LilTorchNativePlugin worker], ^{
        NSFileManager *fm = [NSFileManager defaultManager];
        NSString *docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, YES).firstObject ?: NSTemporaryDirectory();
        NSString *destDir = [docs stringByAppendingPathComponent:subdir];
        [fm createDirectoryAtPath:destDir withIntermediateDirectories:YES attributes:nil error:nil];

        NSMutableArray *out = [NSMutableArray array];
        NSString *canonicalDir = [[destDir stringByStandardizingPath] stringByAppendingString:@"/"];
        NSString *lastError = nil;
        for (NSURL *url in urls) {
            BOOL scoped = [url startAccessingSecurityScopedResource];
            @try {
                NSString *safeName = LTSanitizeFilename(url.lastPathComponent);
                NSString *ext = safeName.pathExtension.lowercaseString ?: @"";
                if (allowed.count > 0 && ![allowed containsObject:ext]) {
                    lastError = [NSString stringWithFormat:@"Unsupported file extension: .%@", ext];
                    continue;
                }
                NSString *unique = [[NSUUID UUID].UUIDString substringToIndex:8];
                NSString *destPath = [destDir stringByAppendingPathComponent:[NSString stringWithFormat:@"%@_%@", unique, safeName]];
                if (![[destPath stringByStandardizingPath] hasPrefix:canonicalDir]) {
                    lastError = @"Rejected unsafe filename from document provider.";
                    continue;
                }
                NSURL *destUrl = [NSURL fileURLWithPath:destPath];

                NSNumber *fSize = nil;
                [url getResourceValue:&fSize forKey:NSURLFileSizeKey error:nil];
                if (fSize && fSize.longLongValue > maxBytes) {
                    lastError = [NSString stringWithFormat:@"File exceeds max size (%lld MB).", maxBytes / (1024LL * 1024LL)];
                    continue;
                }
                NSError *copyErr = nil;
                [fm removeItemAtURL:destUrl error:nil];
                if (![fm copyItemAtURL:url toURL:destUrl error:&copyErr] || copyErr) {
                    lastError = copyErr.localizedDescription ?: @"Could not copy selected file.";
                    continue;
                }
                NSDictionary *attrs = [fm attributesOfItemAtPath:destPath error:nil];
                [out addObject:@{
                    @"path": destPath,
                    @"name": safeName,
                    @"sizeBytes": attrs[NSFileSize] ?: @0,
                    @"extension": ext
                }];
            } @finally {
                if (scoped) [url stopAccessingSecurityScopedResource];
            }
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            if (out.count == 0 && lastError != nil) {
                cb([FlutterError errorWithCode:@"import_error" message:lastError details:nil]);
            } else {
                cb(out);
            }
        });
    });
}

- (void)presentImagePicker:(FlutterMethodCall *)call result:(FlutterResult)result {
    if (self.pendingPickResult) {
        result([FlutterError errorWithCode:@"picker_busy" message:@"A picker is already open." details:nil]);
        return;
    }
    UIViewController *top = [self topViewController];
    if (!top) {
        result([FlutterError errorWithCode:@"no_vc" message:@"No view controller available." details:nil]);
        return;
    }
    NSDictionary *args = [call.arguments isKindOfClass:[NSDictionary class]] ? call.arguments : @{};
    BOOL allowMultiple = [args[@"allowMultiple"] boolValue];
    self.pendingPickResult = result;
    self.pendingSubdir = @"liltorch_attachments";
    self.pendingMaxBytes = 50LL * 1024LL * 1024LL;

    PHPickerConfiguration *config = [[PHPickerConfiguration alloc] init];
    config.filter = [PHPickerFilter imagesFilter];
    config.selectionLimit = allowMultiple ? 10 : 1;
    PHPickerViewController *picker = [[PHPickerViewController alloc] initWithConfiguration:config];
    picker.delegate = self;
    [top presentViewController:picker animated:YES completion:nil];
}

- (void)picker:(PHPickerViewController *)picker didFinishPicking:(NSArray<PHPickerResult *> *)results {
    [picker dismissViewControllerAnimated:YES completion:nil];
    FlutterResult cb = self.pendingPickResult;
    self.pendingPickResult = nil;
    if (!cb) return;
    if (results.count == 0) { cb(@[]); return; }

    NSString *destDir = [NSTemporaryDirectory() stringByAppendingPathComponent:@"liltorch_attachments"];
    [[NSFileManager defaultManager] createDirectoryAtPath:destDir withIntermediateDirectories:YES attributes:nil error:nil];

    dispatch_group_t group = dispatch_group_create();
    NSMutableArray *out = [NSMutableArray array];
    NSObject *lock = [[NSObject alloc] init];

    for (PHPickerResult *item in results) {
        NSItemProvider *provider = item.itemProvider;
        if (![provider hasItemConformingToTypeIdentifier:UTTypeImage.identifier]) continue;
        dispatch_group_enter(group);
        [provider loadFileRepresentationForTypeIdentifier:UTTypeImage.identifier completionHandler:^(NSURL *url, NSError *err) {
            if (url && !err) {
                NSString *safeName = LTSanitizeFilename(url.lastPathComponent);
                NSString *unique = [[NSUUID UUID].UUIDString substringToIndex:8];
                NSString *destPath = [destDir stringByAppendingPathComponent:[NSString stringWithFormat:@"%@_%@", unique, safeName]];
                NSError *copyErr = nil;
                [[NSFileManager defaultManager] removeItemAtPath:destPath error:nil];
                if ([[NSFileManager defaultManager] copyItemAtURL:url toURL:[NSURL fileURLWithPath:destPath] error:&copyErr] && !copyErr) {
                    NSDictionary *attrs = [[NSFileManager defaultManager] attributesOfItemAtPath:destPath error:nil];
                    @synchronized (lock) {
                        [out addObject:@{
                            @"path": destPath,
                            @"name": safeName,
                            @"sizeBytes": attrs[NSFileSize] ?: @0,
                            @"extension": safeName.pathExtension.lowercaseString ?: @"jpg"
                        }];
                    }
                }
            }
            dispatch_group_leave(group);
        }];
    }
    dispatch_group_notify(group, dispatch_get_main_queue(), ^{ cb(out); });
}

- (NSString *)computeSha256:(NSString *)path {
    NSInputStream *stream = [NSInputStream inputStreamWithFileAtPath:path];
    if (!stream) return nil;
    [stream open];
    if (stream.streamStatus == NSStreamStatusError || stream.streamError != nil) {
        [stream close];
        return nil;
    }
    CC_SHA256_CTX ctx;
    CC_SHA256_Init(&ctx);
    uint8_t buf[65536];
    while ([stream hasBytesAvailable]) {
        NSInteger n = [stream read:buf maxLength:sizeof(buf)];
        if (n < 0) {
            [stream close];
            return nil;
        }
        if (n == 0) break;
        CC_SHA256_Update(&ctx, buf, (CC_LONG)n);
    }
    if (stream.streamStatus == NSStreamStatusError || stream.streamError != nil) {
        [stream close];
        return nil;
    }
    [stream close];
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_Final(digest, &ctx);
    NSMutableString *hex = [NSMutableString stringWithCapacity:CC_SHA256_DIGEST_LENGTH * 2];
    for (int i = 0; i < CC_SHA256_DIGEST_LENGTH; i++) {
        [hex appendFormat:@"%02x", digest[i]];
    }
    return hex;
}

@end
