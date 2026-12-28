#import "LilTorchNativePlugin.h"
#import "LilTorchCore.h"
#import <Foundation/Foundation.h>
#include <vector>

@implementation LilTorchNativePlugin
+ (void)registerWithRegistrar:(NSObject<FlutterPluginRegistrar>*)registrar {
    FlutterMethodChannel *channel = [FlutterMethodChannel methodChannelWithName:@"dev.liltorch/runtime.v1" binaryMessenger:registrar.messenger];
    [registrar addMethodCallDelegate:[[LilTorchNativePlugin alloc] init] channel:channel];
}
+ (dispatch_queue_t)worker {
    static dispatch_queue_t q;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ q = dispatch_queue_create("dev.liltorch.runtime", DISPATCH_QUEUE_SERIAL); });
    return q;
}
- (void)detachFromEngineForRegistrar:(NSObject<FlutterPluginRegistrar>*)registrar {
    dispatch_async([LilTorchNativePlugin worker], ^{ lt_unload(); });
}
- (void)handleMethodCall:(FlutterMethodCall*)call result:(FlutterResult)result {
    dispatch_async([LilTorchNativePlugin worker], ^{
        @autoreleasepool {
            id value = nil;
            int rc = 0;
            NSDictionary *args = [call.arguments isKindOfClass:[NSDictionary class]] ? call.arguments : @{};
            if ([call.method isEqualToString:@"load"]) {
                NSString *path = args[@"path"];
                BOOL metal = [args[@"metal"] boolValue];
                if (![path isKindOfClass:[NSString class]]) rc = -1;
                else {
                    rc = lt_load(path.fileSystemRepresentation, metal ? 99 : 0);
                    if (!rc) value = metal ? @"Metal requested" : @"CPU (Apple ARM64)";
                }
            } else if ([call.method isEqualToString:@"begin"]) {
                NSArray *messages = args[@"messages"];
                if (![messages isKindOfClass:[NSArray class]] || messages.count < 1 || messages.count > 64) rc = -1;
                else {
                    std::vector<const char*> roles, texts;
                    for (NSDictionary *m in messages) {
                        if (![m isKindOfClass:[NSDictionary class]] || ![m[@"role"] isKindOfClass:[NSString class]] || ![m[@"content"] isKindOfClass:[NSString class]]) { rc = -1; break; }
                        roles.push_back([m[@"role"] UTF8String]);
                        texts.push_back([m[@"content"] UTF8String]);
                    }
                    if (!rc) rc = lt_begin(roles.data(), texts.data(), (int)roles.size(), [args[@"maxTokens"] intValue]);
                }
            } else if ([call.method isEqualToString:@"next"]) {
                const char *p = nullptr; int n = lt_next(&p);
                if (n < 0) rc = -1;
                else if (n > 0) value = [FlutterStandardTypedData typedDataWithBytes:[NSData dataWithBytes:p length:n]];
            } else if ([call.method isEqualToString:@"reset"]) lt_reset();
            else if ([call.method isEqualToString:@"unload"]) lt_unload();
            else value = FlutterMethodNotImplemented;
            if (rc) value = [FlutterError errorWithCode:@"native_runtime" message:[NSString stringWithUTF8String:lt_error()] ?: @"Native runtime error" details:nil];
            dispatch_async(dispatch_get_main_queue(), ^{ result(value); });
        }
    });
}
@end
