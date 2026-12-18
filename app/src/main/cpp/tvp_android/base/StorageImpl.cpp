// SPDX-License-Identifier: BSD-3-Clause
// Android StorageIntf backend. XP3 indexing and decompression remain in the
// Kotlin parser; this file supplies only the KiriKiriZ storage contracts.

#include "tjsCommHead.h"

#include "StorageImpl.h"
#include "XP3Archive.h"
#include "UtilStreams.h"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <climits>
#include <cstring>
#include <stdexcept>
#include <filesystem>
#include <fstream>
#include <memory>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

// Defined by the shared upstream StorageIntf.cpp media manager.
extern ttstr TVPCurrentMedia;
extern const tjs_char *TVPCannotFindStorage;
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1);

namespace {

constexpr jsize kMaxEntryBytes = 64 * 1024 * 1024;

JavaVM *gJavaVm = nullptr;
std::mutex gProviderMutex;

std::wstring ToWide(JNIEnv *env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar *chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) throw std::runtime_error("Unable to read XP3 entry name");

    std::wstring result;
    result.reserve(static_cast<size_t>(length));
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xDC00 && low <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + low - 0xDC00;
                ++i;
            } else {
                cp = 0xFFFD;
            }
        } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        result.push_back(static_cast<wchar_t>(cp));
    }
    env->ReleaseStringChars(value, chars);
    return result;
}

jstring ToJavaString(JNIEnv *env, const ttstr &value) {
    std::vector<jchar> chars;
    const tjs_char *src = value.c_str();
    for (size_t i = 0; src[i] != 0; ++i) {
        uint32_t cp = static_cast<uint32_t>(src[i]);
#if WCHAR_MAX > 0xFFFF
        if (cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
        if (cp <= 0xFFFF) {
            chars.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000;
            chars.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            chars.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
#else
        chars.push_back(static_cast<jchar>(cp));
#endif
    }
    return env->NewString(chars.data(), static_cast<jsize>(chars.size()));
}

class ScopedEnv {
public:
    ScopedEnv() {
        if (gJavaVm == nullptr) throw std::runtime_error("Java VM is not registered");
        const jint status = gJavaVm->GetEnv(reinterpret_cast<void **>(&env_), JNI_VERSION_1_6);
        if (status == JNI_OK) return;
        if (status != JNI_EDETACHED ||
            gJavaVm->AttachCurrentThread(&env_, nullptr) != JNI_OK) {
            throw std::runtime_error("Unable to attach native storage thread to the JVM");
        }
        attached_ = true;
    }

    ~ScopedEnv() {
        if (attached_ && gJavaVm != nullptr) gJavaVm->DetachCurrentThread();
    }

    JNIEnv *get() const { return env_; }

private:
    JNIEnv *env_ = nullptr;
    bool attached_ = false;
};

class KotlinXp3Provider {
public:
    KotlinXp3Provider(JNIEnv *env, jobject provider)
        : vm_(gJavaVm), provider_(env->NewGlobalRef(provider)) {
        if (vm_ == nullptr || provider_ == nullptr) {
            throw std::runtime_error("Unable to retain the Kotlin XP3 provider");
        }
        jclass cls = env->GetObjectClass(provider);
        if (cls == nullptr) throw std::runtime_error("XP3 provider class is unavailable");
        listMethod_ = env->GetMethodID(cls, "listEntryNames", "()[Ljava/lang/String;");
        readMethod_ = env->GetMethodID(cls, "readEntryBytes", "(Ljava/lang/String;)[B");
        env->DeleteLocalRef(cls);
        if (listMethod_ == nullptr || readMethod_ == nullptr || env->ExceptionCheck()) {
            throw std::runtime_error("XP3 provider does not expose its indexed entry API");
        }

        auto names = static_cast<jobjectArray>(env->CallObjectMethod(provider_, listMethod_));
        if (env->ExceptionCheck() || names == nullptr) {
            throw std::runtime_error("Kotlin XP3 provider failed to enumerate its entries");
        }
        const jsize count = env->GetArrayLength(names);
        if (count > 1000000) {
            env->DeleteLocalRef(names);
            throw std::runtime_error("XP3 archive contains too many entries");
        }
        entries_.reserve(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i) {
            auto item = static_cast<jstring>(env->GetObjectArrayElement(names, i));
            if (item == nullptr) continue;
            ttstr name(ToWide(env, item).c_str());
            env->DeleteLocalRef(item);
            tTVPArchive::NormalizeInArchiveStorageName(name);
            entries_.push_back(name);
        }
        env->DeleteLocalRef(names);
        std::sort(entries_.begin(), entries_.end());
        entries_.erase(std::unique(entries_.begin(), entries_.end()), entries_.end());
    }

    ~KotlinXp3Provider() {
        if (provider_ == nullptr || vm_ == nullptr) return;
        JNIEnv *env = nullptr;
        bool attached = false;
        const jint status = vm_->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED) {
            if (vm_->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
            attached = true;
        } else if (status != JNI_OK) {
            return;
        }
        env->DeleteGlobalRef(provider_);
        if (attached) vm_->DetachCurrentThread();
    }

    const std::vector<ttstr> &entries() const { return entries_; }

    std::vector<uint8_t> Read(const ttstr &entryName) const {
        ScopedEnv scoped;
        JNIEnv *env = scoped.get();
        jstring jname = ToJavaString(env, entryName);
        if (jname == nullptr) throw std::runtime_error("Unable to marshal XP3 entry name");
        auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(provider_, readMethod_, jname));
        env->DeleteLocalRef(jname);
        if (env->ExceptionCheck() || bytes == nullptr) {
            throw std::runtime_error("Kotlin XP3 parser could not read the requested entry");
        }
        const jsize length = env->GetArrayLength(bytes);
        if (length < 0 || length > kMaxEntryBytes) {
            env->DeleteLocalRef(bytes);
            throw std::runtime_error("XP3 entry exceeds the 64 MiB native stream limit");
        }
        std::vector<uint8_t> result(static_cast<size_t>(length));
        if (length != 0) {
            env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte *>(result.data()));
        }
        env->DeleteLocalRef(bytes);
        if (env->ExceptionCheck()) {
            throw std::runtime_error("Unable to copy XP3 entry data from the JVM");
        }
        return result;
    }

private:
    JavaVM *vm_ = nullptr;
    jobject provider_ = nullptr;
    jmethodID listMethod_ = nullptr;
    jmethodID readMethod_ = nullptr;
    std::vector<ttstr> entries_;
};

std::shared_ptr<KotlinXp3Provider> gProvider;
ttstr gArchiveStorageName;
class AndroidXp3Media;

AndroidXp3Media *gXp3Media = nullptr;
class AndroidGameMedia;

std::mutex gGameMediaMutex;
AndroidGameMedia *gGameMedia = nullptr;

class AndroidMemoryStream final : public tTJSBinaryStream {
public:
    explicit AndroidMemoryStream(std::vector<uint8_t> data) : data_(std::move(data)) {}

    tjs_uint64 TJS_INTF_METHOD Seek(tjs_int64 offset, tjs_int whence) override {
        int64_t base = 0;
        switch (whence) {
            case TJS_BS_SEEK_SET: base = 0; break;
            case TJS_BS_SEEK_CUR: base = static_cast<int64_t>(position_); break;
            case TJS_BS_SEEK_END: base = static_cast<int64_t>(data_.size()); break;
            default: return position_;
        }
        if ((offset > 0 && base > INT64_MAX - offset) ||
            (offset < 0 && base < INT64_MIN - offset)) return position_;
        const int64_t next = base + offset;
        if (next < 0 || static_cast<uint64_t>(next) > data_.size()) return position_;
        position_ = static_cast<size_t>(next);
        return position_;
    }

    tjs_uint TJS_INTF_METHOD Read(void *buffer, tjs_uint requested) override {
        if (buffer == nullptr || requested == 0 || position_ >= data_.size()) return 0;
        const size_t count = std::min(static_cast<size_t>(requested), data_.size() - position_);
        std::memcpy(buffer, data_.data() + position_, count);
        position_ += count;
        return static_cast<tjs_uint>(count);
    }

    tjs_uint TJS_INTF_METHOD Write(const void *buffer, tjs_uint requested) override {
        (void)buffer;
        (void)requested;
        return 0;
    }

    tjs_uint64 TJS_INTF_METHOD GetSize() override {
        return static_cast<tjs_uint64>(data_.size());
    }

private:
    std::vector<uint8_t> data_;
    size_t position_ = 0;
};

class AndroidXp3Archive final : public tTVPArchive {
public:
    AndroidXp3Archive(const ttstr &name, std::shared_ptr<KotlinXp3Provider> provider)
        : tTVPArchive(name), provider_(std::move(provider)), entries_(provider_->entries()) {}

    tjs_uint GetCount() override { return static_cast<tjs_uint>(entries_.size()); }
    ttstr GetName(tjs_uint index) override { return entries_.at(index); }

    tTJSBinaryStream *CreateStreamByIndex(tjs_uint index) override {
        if (index >= entries_.size()) throw std::runtime_error("XP3 entry index is out of range");
        return new AndroidMemoryStream(provider_->Read(entries_[index]));
    }

private:
    std::shared_ptr<KotlinXp3Provider> provider_;
    std::vector<ttstr> entries_;
};

std::string ToLowerAscii(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(), [](unsigned char c) {
        return static_cast<char>(c >= 'A' && c <= 'Z' ? c + ('a' - 'A') : c);
    });
    return value;
}

std::string ToUtf8(const ttstr &value) {
    // Storage URI names are ASCII in the Android bridge contract.
    std::string result;
    const tjs_char *p = value.c_str();
    while (*p) {
        uint32_t cp = static_cast<uint32_t>(*p++);
        if (cp <= 0x7F) result.push_back(static_cast<char>(cp));
        else if (cp <= 0x7FF) {
            result.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp <= 0xFFFF) {
            result.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            result.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return result;
}

class AndroidXp3Media final : public iTVPStorageMedia {
public:
    explicit AndroidXp3Media(std::shared_ptr<KotlinXp3Provider> provider,
                             const ttstr &archiveName)
        : provider_(std::move(provider)), archivePath_(archiveName) {
        const std::string full = ToLowerAscii(ToUtf8(archiveName));
        const size_t scheme = full.find("://");
        if (scheme == std::string::npos) {
            archiveRelativeName_ = full;
        } else {
            // StorageIntf passes the normalized "domain/path" pair to media
            // callbacks, not just the path. Match that complete value.
            archiveRelativeName_ = full.substr(scheme + 3);
        }
    }

    void TJS_INTF_METHOD AddRef() override { ++refCount_; }
    void TJS_INTF_METHOD Release() override {
        if (--refCount_ == 0) delete this;
    }
    void TJS_INTF_METHOD GetName(ttstr &name) override { name = TJS_W("xp3"); }
    void TJS_INTF_METHOD NormalizeDomainName(ttstr &name) override {
        name = ttstr(ToLowerAscii(ToUtf8(name)).c_str());
    }
    void TJS_INTF_METHOD NormalizePathName(ttstr &name) override {
        std::string path = ToLowerAscii(ToUtf8(name));
        if (path.empty() || path.front() != '/') path.insert(path.begin(), '/');
        name = ttstr(path.c_str());
    }
    bool TJS_INTF_METHOD CheckExistentStorage(const ttstr &name) override {
        // StorageIntf asks media whether an archive entry exists using the
        // complete "archive>entry" name. This media owns the outer XP3 file;
        // compare only that archive portion before the delimiter.
        std::string normalized = ToLowerAscii(ToUtf8(name));
        const size_t archiveDelimiter = normalized.find('>');
        if (archiveDelimiter != std::string::npos) normalized.resize(archiveDelimiter);
        const bool found = normalized == archiveRelativeName_;
        if (!found) {
            TVPAddLog(ttstr(TJS_W("Android XP3 media name mismatch: ")) +
                      ttstr(normalized.c_str()) + TJS_W(" expected ") +
                      ttstr(archiveRelativeName_.c_str()));
        }
        return found;
    }
    tTJSBinaryStream *TJS_INTF_METHOD Open(const ttstr &name, tjs_uint32 flags) override {
        (void)name;
        (void)flags;
        throw std::runtime_error("Only in-archive XP3 entries can be opened from xp3: media");
    }
    void TJS_INTF_METHOD GetListAt(const ttstr &name, iTVPStorageLister *lister) override {
        if (lister == nullptr) return;
        const std::string domainAndPath = ToLowerAscii(ToUtf8(name));
        const size_t domainEnd = domainAndPath.find('/');
        const std::string prefix = domainEnd == std::string::npos
            ? std::string()
            : domainAndPath.substr(domainEnd + 1);
        for (const ttstr &entry : provider_->entries()) {
            const std::string item = ToLowerAscii(ToUtf8(entry));
            if (item.compare(0, prefix.size(), prefix) == 0) lister->Add(entry);
        }
    }
    void TJS_INTF_METHOD GetLocallyAccessibleName(ttstr &name) override { name = TJS_W(""); }

private:
    std::atomic<tjs_int> refCount_{1};
    std::shared_ptr<KotlinXp3Provider> provider_;
    ttstr archivePath_;
    std::string archiveRelativeName_;
};

class AndroidFileStream final : public tTJSBinaryStream {
public:
    explicit AndroidFileStream(const std::filesystem::path &path)
        : stream_(path, std::ios::binary), size_(0) {
        if (!stream_) throw std::runtime_error("Unable to open Android file storage");
        stream_.seekg(0, std::ios::end);
        size_ = static_cast<uint64_t>(stream_.tellg());
        stream_.seekg(0, std::ios::beg);
    }

    tjs_uint64 TJS_INTF_METHOD Seek(tjs_int64 offset, tjs_int whence) override {
        int64_t base = 0;
        if (whence == TJS_BS_SEEK_SET) base = 0;
        else if (whence == TJS_BS_SEEK_CUR) base = static_cast<int64_t>(position_);
        else if (whence == TJS_BS_SEEK_END) base = static_cast<int64_t>(size_);
        else return position_;
        if ((offset > 0 && base > INT64_MAX - offset) ||
            (offset < 0 && base < INT64_MIN - offset)) return position_;
        const int64_t next = base + offset;
        if (next < 0 || static_cast<uint64_t>(next) > size_) return position_;
        position_ = static_cast<uint64_t>(next);
        stream_.clear();
        stream_.seekg(static_cast<std::streamoff>(position_), std::ios::beg);
        return position_;
    }
    tjs_uint TJS_INTF_METHOD Read(void *buffer, tjs_uint requested) override {
        if (buffer == nullptr || requested == 0 || position_ >= size_) return 0;
        const size_t count = std::min(static_cast<size_t>(requested), static_cast<size_t>(size_ - position_));
        stream_.read(static_cast<char *>(buffer), static_cast<std::streamsize>(count));
        const size_t read = static_cast<size_t>(stream_.gcount());
        position_ += read;
        return static_cast<tjs_uint>(read);
    }
    tjs_uint TJS_INTF_METHOD Write(const void *buffer, tjs_uint requested) override {
        (void)buffer;
        (void)requested;
        return 0;
    }
    tjs_uint64 TJS_INTF_METHOD GetSize() override { return size_; }

private:
    std::ifstream stream_;
    uint64_t size_;
    uint64_t position_ = 0;
};

std::filesystem::path ResolveGamePath(
    const std::filesystem::path &root,
    const ttstr &storagePath,
    bool requireExisting
) {
    // StorageIntf passes "domain/path" to media callbacks. Keep the mounted
    // domain check here as well, then resolve only the path below the game root.
    std::string relative = ToUtf8(storagePath);
    std::replace(relative.begin(), relative.end(), '\\', '/');
    if (relative == "active") {
        relative.clear();
    } else if (relative.rfind("active/", 0) == 0) {
        relative.erase(0, 7);
    } else {
        throw std::runtime_error("Only game://active is mounted in the Android TVP host");
    }
    while (!relative.empty() && relative.front() == '/') relative.erase(relative.begin());

    std::filesystem::path relativePath = std::filesystem::u8path(relative);
    if (relativePath.is_absolute() || relativePath.has_root_name() || relativePath.has_root_directory()) {
        throw std::runtime_error("Absolute paths are not allowed inside game: storage");
    }
    for (const auto &part : relativePath) {
        if (part == "..") {
            throw std::runtime_error("Parent traversal is not allowed inside game: storage");
        }
    }

    const std::filesystem::path candidate = root / relativePath;
    std::error_code ec;
    std::filesystem::path current = root;
    for (const auto &part : relativePath) {
        if (part == "." || part.empty()) continue;
        current /= part;
        const auto status = std::filesystem::symlink_status(current, ec);
        if (ec == std::errc::no_such_file_or_directory) {
            if (requireExisting) throw std::runtime_error("Game storage item does not exist");
            return {};
        }
        if (ec) throw std::runtime_error("Unable to inspect game storage path");
        if (std::filesystem::is_symlink(status)) {
            throw std::runtime_error("Symbolic links are not allowed in game: storage");
        }
    }

    if (!std::filesystem::exists(candidate, ec) || ec) {
        if (requireExisting) throw std::runtime_error("Game storage item does not exist");
        return {};
    }
    const std::filesystem::path canonical = std::filesystem::canonical(candidate, ec);
    if (ec) throw std::runtime_error("Unable to resolve game storage path");
    const std::filesystem::path relativeToRoot = canonical.lexically_relative(root);
    if (relativeToRoot.empty()) {
        if (canonical != root) {
            throw std::runtime_error("Game storage path escaped its root directory");
        }
    } else if (relativeToRoot.is_absolute() || *relativeToRoot.begin() == "..") {
        throw std::runtime_error("Game storage path escaped its root directory");
    }
    return canonical;
}

class AndroidGameMedia final : public iTVPStorageMedia {
public:
    explicit AndroidGameMedia(std::filesystem::path root)
        : root_(std::move(root)) {}

    void TJS_INTF_METHOD AddRef() override { ++refCount_; }
    void TJS_INTF_METHOD Release() override {
        if (--refCount_ == 0) delete this;
    }
    void TJS_INTF_METHOD GetName(ttstr &name) override { name = TJS_W("game"); }
    void TJS_INTF_METHOD NormalizeDomainName(ttstr &name) override {
        if (ToUtf8(name) != "active") {
            throw std::runtime_error("Only game://active is mounted in the Android TVP host");
        }
    }
    void TJS_INTF_METHOD NormalizePathName(ttstr &name) override {
        std::string path = ToUtf8(name);
        std::replace(path.begin(), path.end(), '\\', '/');
        if (path.empty() || path.front() != '/') path.insert(path.begin(), '/');
        name = ttstr(path.c_str());
    }
    bool TJS_INTF_METHOD CheckExistentStorage(const ttstr &name) override {
        try {
            const auto path = ResolveGamePath(root_, name, false);
            if (path.empty()) return false;
            std::error_code ec;
            return std::filesystem::is_regular_file(path, ec) && !ec;
        } catch (...) {
            return false;
        }
    }
    tTJSBinaryStream *TJS_INTF_METHOD Open(const ttstr &name, tjs_uint32 flags) override {
        if ((flags & TJS_BS_ACCESS_MASK) != TJS_BS_READ) {
            throw std::runtime_error("Game storage is mounted read-only");
        }
        const auto path = ResolveGamePath(root_, name, true);
        if (!std::filesystem::is_regular_file(path)) {
            throw std::runtime_error("Only regular game files can be opened as streams");
        }
        return new AndroidFileStream(path);
    }
    void TJS_INTF_METHOD GetListAt(const ttstr &name, iTVPStorageLister *lister) override {
        if (lister == nullptr) return;
        const auto path = ResolveGamePath(root_, name, true);
        if (!std::filesystem::is_directory(path)) {
            throw std::runtime_error("Game storage path is not a directory");
        }
        std::error_code ec;
        for (const auto &item : std::filesystem::directory_iterator(path, ec)) {
            if (ec) throw std::runtime_error("Unable to enumerate game storage directory");
            if (std::filesystem::is_symlink(item.symlink_status())) continue;
            lister->Add(ttstr(item.path().filename().wstring().c_str()));
        }
    }
    void TJS_INTF_METHOD GetLocallyAccessibleName(ttstr &name) override {
        const auto path = ResolveGamePath(root_, name, true);
        name = ttstr(path.wstring().c_str());
    }

private:
    std::atomic<tjs_int> refCount_{1};
    std::filesystem::path root_;
};

class AndroidFileMedia final : public iTVPStorageMedia {
public:
    void TJS_INTF_METHOD AddRef() override { ++refCount_; }
    void TJS_INTF_METHOD Release() override {
        if (--refCount_ == 0) delete this;
    }
    void TJS_INTF_METHOD GetName(ttstr &name) override { name = TJS_W("file"); }
    void TJS_INTF_METHOD NormalizeDomainName(ttstr &name) override {
        if (name.IsEmpty()) name = TJS_W(".");
    }
    void TJS_INTF_METHOD NormalizePathName(ttstr &name) override {
        std::string path = ToUtf8(name);
        std::replace(path.begin(), path.end(), '\\', '/');
        if (path.empty() || path.front() != '/') path.insert(path.begin(), '/');
        name = ttstr(path.c_str());
    }
    bool TJS_INTF_METHOD CheckExistentStorage(const ttstr &name) override {
        std::error_code ec;
        return std::filesystem::is_regular_file(std::filesystem::path(name.AsStdString()), ec);
    }
    tTJSBinaryStream *TJS_INTF_METHOD Open(const ttstr &name, tjs_uint32 flags) override {
        if ((flags & TJS_BS_ACCESS_MASK) != TJS_BS_READ) {
            throw std::runtime_error("Android file media is read-only in this TVP slice");
        }
        return new AndroidFileStream(std::filesystem::path(name.AsStdString()));
    }
    void TJS_INTF_METHOD GetListAt(const ttstr &name, iTVPStorageLister *lister) override {
        if (lister == nullptr) return;
        std::error_code ec;
        for (const auto &item : std::filesystem::directory_iterator(
                 std::filesystem::path(name.AsStdString()), ec)) {
            if (ec) break;
            lister->Add(ttstr(item.path().filename().wstring().c_str()));
        }
    }
    void TJS_INTF_METHOD GetLocallyAccessibleName(ttstr &name) override { /* keep normalized path */ }

private:
    std::atomic<tjs_int> refCount_{1};
};

std::filesystem::path FilePathFromMediaName(const ttstr &name) {
    return std::filesystem::path(name.AsStdString());
}

} // namespace

void TVPClearXP3SegmentCache() {
    // XP3 segments are extracted by the Kotlin parser; no native segment cache exists.
}

void TVPAndroidSetJavaVm(JavaVM *vm) {
    gJavaVm = vm;
}

void TVPAndroidClearArchiveCache() {
    // Exported from the upstream StorageIntf.cpp build-tree patch.
    TVPAndroidClearUpstreamArchiveCache();
}

void TVPAndroidMountXp3Provider(JNIEnv *env, jobject provider, const ttstr &archiveName) {
    if (env == nullptr || provider == nullptr) throw std::invalid_argument("XP3 provider is null");
    TVPAndroidUnmountXp3Provider();

    std::shared_ptr<KotlinXp3Provider> source =
        std::make_shared<KotlinXp3Provider>(env, provider);
    if (source->entries().empty()) throw std::runtime_error("XP3 archive contains no entries");

    AndroidXp3Media *media = new AndroidXp3Media(source, archiveName);
    try {
        TVPRegisterStorageMedia(media);
        media->Release(); // StorageIntf owns its reference.
    } catch (...) {
        media->Release();
        throw;
    }

    // StorageIntf canonicalizes media, domain and path before looking up an
    // archive. Keep the same canonical spelling for TVPOpenArchive's key.
    const ttstr normalizedArchiveName = TVPNormalizeStorageName(archiveName);
    std::lock_guard<std::mutex> guard(gProviderMutex);
    gProvider = std::move(source);
    gArchiveStorageName = normalizedArchiveName;
    gXp3Media = media;
}

void TVPAndroidUnmountXp3Provider() {
    std::lock_guard<std::mutex> guard(gProviderMutex);
    if (gXp3Media != nullptr) {
        TVPAndroidClearArchiveCache();
        TVPUnregisterStorageMedia(gXp3Media);
        gXp3Media = nullptr;
    }
    gProvider.reset();
    gArchiveStorageName.Clear();
}

void TVPAndroidMountGameDirectory(const ttstr &absolutePath) {
    TVPAndroidUnmountGameDirectory();
    const std::filesystem::path requested(absolutePath.AsStdString());
    std::error_code ec;
    const std::filesystem::path root = std::filesystem::canonical(requested, ec);
    if (ec || !std::filesystem::is_directory(root)) {
        throw std::runtime_error("Game directory must be an existing readable folder");
    }
    AndroidGameMedia *media = new AndroidGameMedia(root);
    try {
        TVPRegisterStorageMedia(media);
        media->Release(); // StorageIntf owns its reference.
    } catch (...) {
        media->Release();
        throw;
    }
    std::lock_guard<std::mutex> guard(gGameMediaMutex);
    gGameMedia = media;
}

void TVPAndroidUnmountGameDirectory() {
    std::lock_guard<std::mutex> guard(gGameMediaMutex);
    if (gGameMedia != nullptr) {
        TVPClearStorageCaches();
        TVPUnregisterStorageMedia(gGameMedia);
        gGameMedia = nullptr;
    }
}

tTVPArchive *TVPOpenArchive(const ttstr &name) {
    std::lock_guard<std::mutex> guard(gProviderMutex);
    if (!gProvider || name != gArchiveStorageName) {
        TVPAddLog(ttstr(TJS_W("Android XP3 archive key mismatch: ")) +
                  name + TJS_W(" expected ") + gArchiveStorageName);
        TVPThrowExceptionMessage(TVPCannotFindStorage, name);
        return nullptr;
    }
    return new AndroidXp3Archive(name, gProvider);
}

ttstr TVPGetTemporaryName() {
    static std::atomic<uint64_t> counter{0};
    return ttstr(TJS_W("file://./ramen-temp-")) + ttstr(std::to_wstring(++counter).c_str());
}

ttstr TVPGetAppPath() {
    return ttstr(TJS_W("file://./"));
}

void TVPPreNormalizeStorageName(ttstr &name) {
    tjs_char *p = name.Independ();
    while (*p) {
        if (*p == TJS_W('\\')) *p = TJS_W('/');
        ++p;
    }
    name.FixLen();
}

iTVPStorageMedia *TVPCreateFileMedia() {
    TVPCurrentMedia = TJS_W("file");
    return new AndroidFileMedia();
}

bool TVPRemoveFile(const ttstr &name) {
    std::error_code ec;
    return std::filesystem::remove(FilePathFromMediaName(name), ec) && !ec;
}

bool TVPRemoveFolder(const ttstr &name) {
    std::error_code ec;
    return std::filesystem::remove(FilePathFromMediaName(name), ec) && !ec;
}

bool TVPCreateFolders(const ttstr &folder) {
    std::error_code ec;
    std::filesystem::create_directories(FilePathFromMediaName(folder), ec);
    return !ec;
}

// Factory for the shared StorageIntf native class.
tTJSNativeClass *TVPCreateNativeClass_Storages() {
    return new tTJSNC_Storages();
}
