// SPDX-License-Identifier: LicenseRef-Mocha-1.0
#import "BellSettingsIconBridge.h"
#import <dlfcn.h>
#import <os/log.h>
#import <math.h>
#import <string.h>

// Signatures from the iOS 26 Preferences, IconServices and IconFoundation
// runtime headers. Typed receivers keep ARC from selecting a UIKit method
// with the same selector and a different return type (e.g. placeholder).
// These are declarations only; the private frameworks are resolved at runtime.
@interface UIImage (BellSettingsIconRuntime)
+ (id)ps_settingsIconImageDescriptor;
+ (id)ps_synchronousIconWithApplicationBundleIdentifier:(NSString *)bundleIdentifier;
@end

@protocol BellIconParserRuntime <NSObject>
- (instancetype)initWithConfigurationDictionary:(NSDictionary *)dictionary;
- (NSString *)symbolName;
- (long long)renderingMode;
@end

@protocol BellIconColorRuntime <NSObject>
- (instancetype)initWithRed:(double)red green:(double)green blue:(double)blue alpha:(double)alpha;
- (instancetype)initWithWhite:(double)white alpha:(double)alpha;
@end

@protocol BellIconConfigurationRuntime <NSObject>
- (void)setEnclosureColors:(NSArray *)colors;
- (void)setSymbolColors:(NSArray *)colors;
- (void)setRenderingMode:(long long)mode;
@end

@protocol BellIconFactoryRuntime <NSObject>
- (instancetype)initWithSymbolName:(NSString *)symbol configuration:(id)configuration;
- (instancetype)initWithApplicationBundleIdentifier:(NSString *)bundleIdentifier;
- (id)imageForImageDescriptor:(id)descriptor;
@end

@protocol BellIconDescriptorRuntime <NSObject>
- (void)setSize:(CGSize)size;
- (void)setScale:(double)scale;
@end

@protocol BellIconImageRuntime <NSObject>
- (CGImageRef)cgImage;
- (double)scale;
- (BOOL)placeholder;
@end

static BOOL BellTypeMatches(const char *actual, const char *expected) {
    if (!actual || !expected) return NO;
    while (*actual && strchr("rnNoORV", *actual)) actual++;
    if (*expected == '@') return *actual == '@';
    if (*expected == '^' && strstr(expected, "CGImage")) {
        return *actual == '^' && strstr(actual, "CGImage") != NULL;
    }
    return strcmp(actual, expected) == 0;
}

static BOOL BellSignature(id receiver, SEL selector, const char *result,
                          NSUInteger count, const char * const *args) {
    if (!receiver || ![receiver respondsToSelector:selector]) return NO;
    NSMethodSignature *sig = [receiver methodSignatureForSelector:selector];
    if (!sig || sig.numberOfArguments != count + 2 ||
        !BellTypeMatches(sig.methodReturnType, result)) return NO;
    for (NSUInteger i = 0; i < count; ++i)
        if (!BellTypeMatches([sig getArgumentTypeAtIndex:i + 2], args[i])) return NO;
    return YES;
}

static BOOL BellObject0(id obj, SEL sel) {
    return BellSignature(obj, sel, @encode(id), 0, NULL);
}
static BOOL BellObject1(id obj, SEL sel) {
    const char *args[] = { @encode(id) };
    return BellSignature(obj, sel, @encode(id), 1, args);
}
static BOOL BellObject2(id obj, SEL sel) {
    const char *args[] = { @encode(id), @encode(id) };
    return BellSignature(obj, sel, @encode(id), 2, args);
}
static BOOL BellVoid1(id obj, SEL sel, const char *arg) {
    const char *args[] = { arg };
    return BellSignature(obj, sel, @encode(void), 1, args);
}

static void BellLoadIconFrameworks(void) {
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        // Keep handles live for process lifetime. Loading may be unavailable
        // in a third-party process; checked selectors below handle that normally.
        dlopen("/System/Library/PrivateFrameworks/IconFoundation.framework/IconFoundation", RTLD_LAZY | RTLD_LOCAL);
        dlopen("/System/Library/PrivateFrameworks/IconServices.framework/IconServices", RTLD_LAZY | RTLD_LOCAL);
        dlopen("/System/Library/PrivateFrameworks/Preferences.framework/Preferences", RTLD_LAZY | RTLD_LOCAL);
    });
}

static id BellSettingsDescriptor(void) {
    Class descriptorClass = NSClassFromString(@"ISImageDescriptor");
    if (!descriptorClass ||
        !BellObject0(UIImage.class, @selector(ps_settingsIconImageDescriptor))) return nil;
    id descriptor = [UIImage ps_settingsIconImageDescriptor];
    return [descriptor isKindOfClass:descriptorClass] ? descriptor : nil;
}

static UIImage *BellRenderIcon(id<BellIconFactoryRuntime> icon, id descriptor,
                              size_t minimumPixels, size_t maximumPixels) {
    if (!descriptor || !BellObject1(icon, @selector(imageForImageDescriptor:))) return nil;
    Class imageClass = NSClassFromString(@"IFImage");
    // cgImage is borrowed from IFImage. Keep its owner alive through UIImage creation.
    __attribute__((objc_precise_lifetime)) id<BellIconImageRuntime> image = [icon imageForImageDescriptor:descriptor];
    if (!imageClass || ![image isKindOfClass:imageClass] ||
        !BellSignature(image, @selector(cgImage), @encode(CGImageRef), 0, NULL) ||
        !BellSignature(image, @selector(scale), @encode(double), 0, NULL) ||
        !BellSignature(image, @selector(placeholder), @encode(BOOL), 0, NULL) ||
        [image placeholder]) return nil;
    CGImageRef cg = [image cgImage];
    double scale = [image scale];
    if (!cg || !isfinite(scale) || scale <= 0 || scale > 8) return nil;
    size_t width = CGImageGetWidth(cg), height = CGImageGetHeight(cg);
    if (width < minimumPixels || height < minimumPixels ||
        width > maximumPixels || height > maximumPixels) return nil;
    return [UIImage imageWithCGImage:cg scale:scale orientation:UIImageOrientationUp];
}

static UIImage *BellRenderSettingsIcon(NSString *symbol, uint32_t rgb) {
    BellLoadIconFrameworks();
    Class parserClass = NSClassFromString(@"ISGraphicIconConfigurationParser");
    Class configurationClass = NSClassFromString(@"ISGraphicIconConfiguration");
    Class colorClass = NSClassFromString(@"IFColor");
    Class iconClass = NSClassFromString(@"ISIconFactory");
    id descriptor = BellSettingsDescriptor();
    if (!parserClass || !configurationClass || !colorClass || !iconClass || !descriptor) return nil;

    // Ask the native parser for its symbol and rendering mode; do not invent
    // rendering-mode enums or rely on undocumented color string formatting.
    id<BellIconParserRuntime> parser = [parserClass alloc];
    if (!BellObject1(parser, @selector(initWithConfigurationDictionary:))) return nil;
    parser = [parser initWithConfigurationDictionary:@{@"ISSymbolName": symbol}];
    if (![parser isKindOfClass:parserClass] ||
        !BellObject0(parser, @selector(symbolName)) ||
        !BellSignature(parser, @selector(renderingMode), @encode(long long), 0, NULL)) return nil;
    NSString *resolved = [parser symbolName];
    if (![resolved isKindOfClass:NSString.class] || ![resolved isEqualToString:symbol]) return nil;

    // The actual iOS 26 IFColor initializers take four/two doubles.
    id<BellIconColorRuntime> enclosure = [colorClass alloc];
    id<BellIconColorRuntime> ink = [colorClass alloc];
    const char *rgba[] = { @encode(double), @encode(double), @encode(double), @encode(double) };
    const char *wa[] = { @encode(double), @encode(double) };
    if (!BellSignature(enclosure, @selector(initWithRed:green:blue:alpha:), @encode(id), 4, rgba) ||
        !BellSignature(ink, @selector(initWithWhite:alpha:), @encode(id), 2, wa)) return nil;
    enclosure = [enclosure initWithRed:((rgb >> 16) & 255) / 255.0
                                green:((rgb >> 8) & 255) / 255.0
                                 blue:(rgb & 255) / 255.0 alpha:1.0];
    ink = [ink initWithWhite:1.0 alpha:1.0];
    if (![enclosure isKindOfClass:colorClass] || ![ink isKindOfClass:colorClass]) return nil;
    id<BellIconConfigurationRuntime> config = [[configurationClass alloc] init];
    if (![config isKindOfClass:configurationClass] ||
        !BellVoid1(config, @selector(setEnclosureColors:), @encode(id)) ||
        !BellVoid1(config, @selector(setSymbolColors:), @encode(id)) ||
        !BellVoid1(config, @selector(setRenderingMode:), @encode(long long))) return nil;
    [config setEnclosureColors:@[enclosure]];
    [config setSymbolColors:@[ink]];
    [config setRenderingMode:[parser renderingMode]];

    id<BellIconFactoryRuntime> icon = [iconClass alloc];
    if (!BellObject2(icon, @selector(initWithSymbolName:configuration:))) return nil;
    icon = [icon initWithSymbolName:symbol configuration:config];
    return BellRenderIcon(icon, descriptor, 1, 512);
}

static UIImage *BellRenderLargeAppIcon(NSString *bundleIdentifier, CGFloat pointSize, double scale) {
    Class descriptorClass = NSClassFromString(@"ISImageDescriptor");
    Class iconClass = NSClassFromString(@"ISIconFactory");
    id original = BellSettingsDescriptor();
    if (!descriptorClass || !iconClass || !original ||
        ![original conformsToProtocol:@protocol(NSCopying)] ||
        !BellObject0(original, @selector(copy))) return nil;
    // Copy the actual Settings descriptor, preserving its native appearance,
    // mask, contrast, variant, shape and other policy. Only size/scale change.
    id<BellIconDescriptorRuntime> descriptor = [original copy];
    if (descriptor == original || ![descriptor isKindOfClass:descriptorClass] ||
        !BellVoid1(descriptor, @selector(setSize:), @encode(CGSize)) ||
        !BellVoid1(descriptor, @selector(setScale:), @encode(double))) return nil;
    [descriptor setSize:CGSizeMake(pointSize, pointSize)];
    [descriptor setScale:scale];
    id<BellIconFactoryRuntime> icon = [iconClass alloc];
    if (!BellObject1(icon, @selector(initWithApplicationBundleIdentifier:))) return nil;
    icon = [icon initWithApplicationBundleIdentifier:bundleIdentifier];
    // A descriptor is a request, not proof of image resolution.
    return BellRenderIcon(icon, descriptor, (size_t)ceil(pointSize * scale), 4096);
}

UIImage *BellSettingsNativeIcon(NSString *symbol, uint32_t rgb, UITraitCollection *traits) {
    if (!NSThread.isMainThread || !symbol.length || !traits) return nil;
    __block UIImage *result = nil;
    @try {
        [traits performAsCurrentTraitCollection:^{
            result = BellRenderSettingsIcon(symbol, rgb);
        }];
    } @catch (NSException *exception) {
        static dispatch_once_t once;
        dispatch_once(&once, ^{
            os_log_error(OS_LOG_DEFAULT, "Native Settings icon renderer rejected a request; using the portable fallback.");
        });
        return nil;
    }
    return result;
}

UIImage *BellSettingsNativeAppIcon(NSString *bundleIdentifier, CGFloat pointSize, UITraitCollection *traits) {
    if (!NSThread.isMainThread || !traits || !bundleIdentifier.length ||
        ![bundleIdentifier isEqualToString:NSBundle.mainBundle.bundleIdentifier] ||
        !isfinite(pointSize) || pointSize < 1 || pointSize > 256) return nil;
    double scale = traits.displayScale;
    if (!isfinite(scale) || scale < 1 || scale > 8) return nil;
    __block UIImage *result = nil;
    @try {
        BellLoadIconFrameworks();
        [traits performAsCurrentTraitCollection:^{
            result = BellRenderLargeAppIcon(bundleIdentifier, pointSize, scale);
        }];
    } @catch (NSException *exception) {
        result = nil;
    }
    if (result) return [result imageWithRenderingMode:UIImageRenderingModeAlwaysOriginal];

    // A failed high-res request may still produce a usable small native icon.
    // Swift checks the actual pixels before sizing it, and considers compiled
    // primary asset metadata before displaying a smaller native result.
    @try {
        BellLoadIconFrameworks();
        if (!BellObject1(UIImage.class, @selector(ps_synchronousIconWithApplicationBundleIdentifier:))) return nil;
        [traits performAsCurrentTraitCollection:^{
            id candidate = [UIImage ps_synchronousIconWithApplicationBundleIdentifier:bundleIdentifier];
            if ([candidate isKindOfClass:UIImage.class]) {
                UIImage *image = candidate;
                if (isfinite(image.size.width) && isfinite(image.size.height) &&
                    image.size.width > 0 && image.size.height > 0)
                    result = [image imageWithRenderingMode:UIImageRenderingModeAlwaysOriginal];
            }
        }];
    } @catch (NSException *exception) {
        return nil;
    }
    return result;
}
