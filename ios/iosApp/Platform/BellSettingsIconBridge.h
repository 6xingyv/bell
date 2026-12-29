// SPDX-License-Identifier: LicenseRef-Mocha-1.0
#import <UIKit/UIKit.h>
NS_ASSUME_NONNULL_BEGIN
/// Opportunistic on-device Settings renderer. nil preserves Bell's portable icon.
FOUNDATION_EXPORT UIImage * _Nullable BellSettingsNativeIcon(NSString *symbol, uint32_t rgb, UITraitCollection *traits);
/// The Settings application icon factory, limited to our own installed bundle.
FOUNDATION_EXPORT UIImage * _Nullable BellSettingsNativeAppIcon(NSString *bundleIdentifier, CGFloat pointSize, UITraitCollection *traits);
NS_ASSUME_NONNULL_END
