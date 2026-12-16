// iOS Obj-C++ wrapper over the portable probe ABI (same header as JNI).
// Built by CMake/Xcode into ShamanCore; see ShamanCore.podspec. Not built
// on Linux CI yet, but it shares 100% of the C++ below the wrapper.
#import <Foundation/Foundation.h>

#include "../shaman_probe.h"

@interface ShamanCore : NSObject
+ (NSString*)version;
+ (NSInteger)builtinProviders;
+ (NSInteger)builtinModels;
@end

@implementation ShamanCore
+ (NSString*)version {
  return [NSString stringWithUTF8String:shaman_probe_version()];
}
+ (NSInteger)builtinProviders {
  return (NSInteger)shaman_probe_providers();
}
+ (NSInteger)builtinModels {
  return (NSInteger)shaman_probe_models();
}
@end
