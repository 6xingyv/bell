// SPDX-License-Identifier: LicenseRef-Mocha-1.0
#import <AppKit/AppKit.h>
#import <MediaPlayer/MediaPlayer.h>
#import <jni.h>
#import <math.h>
#import <stdatomic.h>
#import <stdbool.h>
#import <stdint.h>

enum { BellIdle, BellBuffering, BellPlaying, BellPaused };
enum { BellPlay, BellPause, BellNext, BellPrevious, BellSeek, BellStop, BellToggle };

@interface BellMacMedia : NSObject {
@public
    JavaVM *vm;
    jobject listener;
    jmethodID receiveCommand;
    jlong token;
    _Atomic(jlong) revision;
    _Atomic(int) status;
    _Atomic(bool) canSeek;
}
@property(nonatomic, strong) NSMutableArray<MPRemoteCommand *> *commands;
@property(nonatomic, strong) NSMutableArray *targets;
@property(nonatomic, strong) NSMutableArray<NSNumber *> *oldEnabled;
@property(nonatomic, strong) NSMutableDictionary *info;
@end
@implementation BellMacMedia
@end

// The Apple center is process-wide; mutate its state only on the Cocoa main queue.
static BellMacMedia *current;
static _Atomic(jlong) nextToken = 1;

static JNIEnv *GetEnv(JavaVM *vm, bool *attached) {
    JNIEnv *env = NULL;
    *attached = false;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThreadAsDaemon(vm, (void **)&env, NULL) != JNI_OK) return NULL;
        *attached = true;
    }
    return env;
}

static void ReleaseListener(BellMacMedia *session) {
    bool attached;
    JNIEnv *env = GetEnv(session->vm, &attached);
    if (env && session->listener) {
        (*env)->DeleteGlobalRef(env, session->listener);
        session->listener = NULL;
    }
    if (attached) (*session->vm)->DetachCurrentThread(session->vm);
}

static void Invalidate(BellMacMedia *s) {
    atomic_store(&s->status, BellIdle);
    for (NSUInteger i = 0; i < s.commands.count; ++i) {
        [s.commands[i] removeTarget:s.targets[i]];
        s.commands[i].enabled = s.oldEnabled[i].boolValue;
    }
    [s.commands removeAllObjects];
    [s.targets removeAllObjects];
    [s.oldEnabled removeAllObjects];
    [MPNowPlayingInfoCenter defaultCenter].playbackState = MPNowPlayingPlaybackStateStopped;
    [MPNowPlayingInfoCenter defaultCenter].nowPlayingInfo = nil;
    ReleaseListener(s);
}

static void Register(BellMacMedia *s, MPRemoteCommand *command, int action) {
    __weak BellMacMedia *weakSession = s;
    id target = [command addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent *event) {
        BellMacMedia *session = weakSession;
        if (!session) return MPRemoteCommandHandlerStatusNoActionableNowPlayingItem;
        int observedStatus = atomic_load(&session->status);
        if (observedStatus == BellIdle) return MPRemoteCommandHandlerStatusNoActionableNowPlayingItem;
        jlong eventRevision = atomic_load(&session->revision);
        jlong positionMs = 0;
        if (action == BellSeek) {
            if (!atomic_load(&session->canSeek) ||
                ![event isKindOfClass:[MPChangePlaybackPositionCommandEvent class]]) {
                return MPRemoteCommandHandlerStatusCommandFailed;
            }
            double time = ((MPChangePlaybackPositionCommandEvent *)event).positionTime;
            if (!isfinite(time) || time < 0.0 || time > (double)(INT64_MAX / 1000)) {
                return MPRemoteCommandHandlerStatusCommandFailed;
            }
            positionMs = (jlong)(time * 1000.0);
        }
        int resolved = action == BellToggle ? (observedStatus == BellPlaying || observedStatus == BellBuffering ? BellPause : BellPlay) : action;
        dispatch_async(dispatch_get_main_queue(), ^{
            if (current != session || atomic_load(&session->status) == BellIdle ||
                eventRevision != atomic_load(&session->revision) || !session->listener) return;
            bool attached;
            JNIEnv *env = GetEnv(session->vm, &attached);
            if (env) {
                (*env)->CallVoidMethod(env, session->listener, session->receiveCommand,
                                       (jint)resolved, eventRevision, positionMs);
                if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
                if (attached) (*session->vm)->DetachCurrentThread(session->vm);
            }
        });
        return MPRemoteCommandHandlerStatusSuccess;
    }];
    [s.commands addObject:command];
    [s.targets addObject:target];
    [s.oldEnabled addObject:@(command.enabled)];
    command.enabled = NO;
}

static NSString *CopyString(JNIEnv *env, jstring string) {
    if (!string) return @"";
    const jchar *chars = (*env)->GetStringChars(env, string, NULL);
    if (!chars) return @"";
    NSString *result = [[NSString alloc] initWithCharacters:(const unichar *)chars
                                                    length:(NSUInteger)(*env)->GetStringLength(env, string)];
    (*env)->ReleaseStringChars(env, string, chars);
    return result;
}

JNIEXPORT jlong JNICALL
Java_com_mocharealm_bell_desktop_media_MacMediaNative_open(JNIEnv *env, jobject self, jobject callback) {
    (void)self;
    @autoreleasepool {
        BellMacMedia *s = [BellMacMedia new];
        if ((*env)->GetJavaVM(env, &s->vm) != JNI_OK) return 0;
        jclass callbackType = (*env)->GetObjectClass(env, callback);
        if (!callbackType) return 0;
        s->receiveCommand = (*env)->GetMethodID(env, callbackType, "onCommand", "(IJJ)V");
        (*env)->DeleteLocalRef(env, callbackType);
        if (!s->receiveCommand) return 0;
        s->listener = (*env)->NewGlobalRef(env, callback);
        if (!s->listener) return 0;
        s->token = atomic_fetch_add(&nextToken, 1);
        atomic_init(&s->revision, 0);
        atomic_init(&s->status, BellIdle);
        atomic_init(&s->canSeek, false);
        dispatch_async(dispatch_get_main_queue(), ^{
            if (current) Invalidate(current);
            s.commands = [NSMutableArray array];
            s.targets = [NSMutableArray array];
            s.oldEnabled = [NSMutableArray array];
            current = s;
            MPRemoteCommandCenter *commands = [MPRemoteCommandCenter sharedCommandCenter];
            Register(s, commands.playCommand, BellPlay);
            Register(s, commands.pauseCommand, BellPause);
            Register(s, commands.nextTrackCommand, BellNext);
            Register(s, commands.previousTrackCommand, BellPrevious);
            Register(s, commands.changePlaybackPositionCommand, BellSeek);
            Register(s, commands.stopCommand, BellStop);
            Register(s, commands.togglePlayPauseCommand, BellToggle);
        });
        return s->token;
    }
}

JNIEXPORT void JNICALL
Java_com_mocharealm_bell_desktop_media_MacMediaNative_update(
    JNIEnv *env, jobject self, jlong token, jlong newRevision, jint newStatus,
    jlong positionMs, jlong durationMs, jboolean seekable, jstring title, jstring artist, jstring album) {
    (void)self;
    @autoreleasepool {
        NSString *t = CopyString(env, title), *a = CopyString(env, artist), *albumName = CopyString(env, album);
        dispatch_async(dispatch_get_main_queue(), ^{
            BellMacMedia *s = current;
            if (!s || s->token != token) return;
            // Common desktop state uses revision 0 to close the active item.
            // An idle publication must still remove the previous metadata.
            if (newStatus != BellIdle && newRevision < atomic_load(&s->revision)) return;
            if (newRevision != atomic_load(&s->revision) || newStatus == BellIdle) s.info = nil;
            atomic_store(&s->revision, newRevision);
            atomic_store(&s->status, newStatus);
            atomic_store(&s->canSeek, seekable && durationMs > 0);
            for (NSUInteger i = 0; i < s.commands.count; ++i) {
                s.commands[i].enabled = newStatus != BellIdle && (i != BellSeek || atomic_load(&s->canSeek));
            }
            MPNowPlayingInfoCenter *center = [MPNowPlayingInfoCenter defaultCenter];
            if (newStatus == BellIdle) {
                center.playbackState = MPNowPlayingPlaybackStateStopped;
                center.nowPlayingInfo = nil;
                return;
            }
            if (!s.info) s.info = [NSMutableDictionary dictionary];
            s.info[MPMediaItemPropertyTitle] = t;
            s.info[MPMediaItemPropertyArtist] = a;
            s.info[MPMediaItemPropertyAlbumTitle] = albumName;
            double clamped = (double)MAX(0, durationMs > 0 ? MIN(positionMs, durationMs) : positionMs);
            s.info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = @(clamped / 1000.0);
            s.info[MPMediaItemPropertyPlaybackDuration] = durationMs > 0 ? @((double)durationMs / 1000.0) : nil;
            s.info[MPNowPlayingInfoPropertyPlaybackRate] = @(newStatus == BellPlaying ? 1.0 : 0.0);
            s.info[MPNowPlayingInfoPropertyMediaType] = @(MPNowPlayingInfoMediaTypeAudio);
            center.nowPlayingInfo = [s.info copy];
            center.playbackState = newStatus == BellPlaying ? MPNowPlayingPlaybackStatePlaying : MPNowPlayingPlaybackStatePaused;
        });
    }
}

JNIEXPORT void JNICALL
Java_com_mocharealm_bell_desktop_media_MacMediaNative_artwork(
    JNIEnv *env, jobject self, jlong token, jlong artRevision, jbyteArray bytes) {
    (void)self;
    @autoreleasepool {
        NSMutableData *data = nil;
        if (bytes) {
            jsize count = (*env)->GetArrayLength(env, bytes);
            if (count > 0 && count <= 8 * 1024 * 1024) {
                data = [NSMutableData dataWithLength:(NSUInteger)count];
                if (data) (*env)->GetByteArrayRegion(env, bytes, 0, count, data.mutableBytes);
            }
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            BellMacMedia *s = current;
            if (!s || s->token != token || !s.info || artRevision != atomic_load(&s->revision)) return;
            NSImage *image = data ? [[NSImage alloc] initWithData:data] : nil;
            MPMediaItemArtwork *artwork = nil;
            if (image.valid && image.size.width > 0 && image.size.height > 0) {
                artwork = [[MPMediaItemArtwork alloc] initWithBoundsSize:image.size requestHandler:^NSImage *(CGSize size) {
                    return [NSImage imageWithSize:size flipped:NO drawingHandler:^BOOL(NSRect rect) {
                        [image drawInRect:rect fromRect:NSZeroRect operation:NSCompositingOperationCopy fraction:1.0];
                        return YES;
                    }];
                }];
            }
            s.info[MPMediaItemPropertyArtwork] = artwork;
            [MPNowPlayingInfoCenter defaultCenter].nowPlayingInfo = [s.info copy];
        });
    }
}

JNIEXPORT void JNICALL
Java_com_mocharealm_bell_desktop_media_MacMediaNative_close(JNIEnv *env, jobject self, jlong token) {
    (void)env;
    (void)self;
    dispatch_async(dispatch_get_main_queue(), ^{
        if (!current || current->token != token) return;
        Invalidate(current);
        current = nil;
    });
}
