// SPDX-FileCopyrightText: 2026 Argentroom Android contributors
// SPDX-License-Identifier: GPL-3.0-only
// Bounded, caller-supplied scratch snapshot for LibRaw's open_buffer path.
#ifndef SPECTRAFILM_RAW_INPUT_SNAPSHOT_H
#define SPECTRAFILM_RAW_INPUT_SNAPSHOT_H

#include "raw_decoder.h"

#include <cerrno>
#include <cstdint>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace argentroom {

class ScopedFd final {
 public:
    explicit ScopedFd(int fd) noexcept : fd_(fd) {}
    ~ScopedFd() {
        if (fd_ >= 0) ::close(fd_);
    }
    ScopedFd(const ScopedFd&) = delete;
    ScopedFd& operator=(const ScopedFd&) = delete;
    int get() const noexcept { return fd_; }

 private:
    int fd_;
};

class RawInputSnapshot final {
 public:
    RawInputSnapshot() = default;
    ~RawInputSnapshot() {
        if (editingMap_ != MAP_FAILED) ::munmap(editingMap_, length_);
        if (mapped_ != MAP_FAILED) ::munmap(mapped_, length_);
        if (scratch_ >= 0) ::close(scratch_);
    }
    RawInputSnapshot(const RawInputSnapshot&) = delete;
    RawInputSnapshot& operator=(const RawInputSnapshot&) = delete;

    const uint8_t* data() const noexcept {
        return usable_ && !editing_ ? static_cast<const uint8_t*>(mapped_) : nullptr;
    }
    size_t size() const noexcept { return length_; }

    enum class EditResult { unavailable, edited, rejected, restore_failed };

    // One call-local, unlinked snapshot owns every mapping. Create a
    // temporary MAP_PRIVATE writable view of the SAME scratch only when
    // metadata normalization is necessary. The original read-only view is
    // retained until protection of the new view is demonstrably read-only.
    // This avoids assuming that a failed mprotect(RW) changed no pages:
    // POSIX permits partial protection changes on some errors.
    template<class Edit, class Protect = decltype(&::mprotect),
             class Map = decltype(&::mmap)>
    EditResult editPrivateMetadata(Edit&& edit, Protect protect = &::mprotect,
                                   Map map = &::mmap) {
        if (!usable_ || editing_ || edited_ || mapped_ == MAP_FAILED || editingMap_ != MAP_FAILED ||
            length_ == 0U)
            return EditResult::unavailable;
        editingMap_ = map(nullptr,length_,PROT_READ | PROT_WRITE,MAP_PRIVATE,scratch_,0);
        if (editingMap_ == MAP_FAILED) return EditResult::unavailable;
        editing_ = true;
        auto discardEdit = [&]() noexcept {
            if (::munmap(editingMap_,length_) != 0) {
                usable_ = false;
                return false; // Destructor retains ownership of this view.
            }
            editingMap_ = MAP_FAILED;
            return true;
        };
        auto restore = [&]() noexcept {
            if (protect(editingMap_,length_,PROT_READ) == 0) return true;
            // Never pass any view to LibRaw after failed restoration. The
            // failed writable mapping is discarded; the destructor will
            // also retry its cleanup if unmapping itself was refused.
            usable_ = false;
            (void)discardEdit();
            editing_ = false;
            return false;
        };
        bool accepted;
        try {
            accepted = edit(static_cast<uint8_t*>(editingMap_), length_);
        } catch (...) {
            if (restore()) (void)discardEdit();
            editing_ = false;
            throw;
        }
        if (!restore()) return EditResult::restore_failed;
        if (!accepted) {
            const bool removed = discardEdit();
            editing_ = false;
            return removed ? EditResult::rejected : EditResult::restore_failed;
        }
        // Only a successfully validated, read-only private view can become
        // the decoder's source. No full encoded-input copy or shared write.
        if (::munmap(mapped_,length_) != 0) {
            usable_ = false;
            (void)discardEdit();
            editing_ = false;
            return EditResult::restore_failed;
        }
        mapped_ = editingMap_;
        editingMap_ = MAP_FAILED;
        editing_ = false;
        edited_ = true;
        return EditResult::edited;
    }

    bool load(int sourceFd, int scratchFd, const DecodeOptions& options,
              DecodeResult* result) {
        constexpr size_t kLimit = sizeof(void*) >= 8
            ? 512U * 1024U * 1024U : 64U * 1024U * 1024U;
        auto fail = [&](const char* message, int status = SFRAW_ERR_INPUT) {
            result->status = status;
            result->error = message;
            return false;
        };
        if (scratch_ >= 0 || mapped_ != MAP_FAILED || length_ != 0U)
            return fail("RAW snapshot is single-use");
        struct stat sourceStat{}, scratchStat{};
        if (sourceFd < 0 || scratchFd < 0 ||
            ::fstat(sourceFd, &sourceStat) != 0 ||
            ::fstat(scratchFd, &scratchStat) != 0) {
            return fail("invalid RAW source or scratch descriptor");
        }
        if (!S_ISREG(scratchStat.st_mode) || scratchStat.st_nlink != 0 ||
            scratchStat.st_size != 0) {
            return fail("RAW scratch must be an empty unlinked regular file");
        }
        if (sourceStat.st_dev == scratchStat.st_dev &&
            sourceStat.st_ino == scratchStat.st_ino) {
            return fail("RAW source and scratch refer to the same file");
        }
        const int flags = ::fcntl(scratchFd, F_GETFL);
        if (flags < 0 || (flags & O_ACCMODE) != O_RDWR) {
            return fail("RAW scratch must be open for reading and writing");
        }
        // A regular file's remaining size is an early rejection only. Actual
        // read counts remain authoritative if the source grows while copying.
        if (S_ISREG(sourceStat.st_mode) && sourceStat.st_size >= 0) {
            const off_t position = ::lseek(sourceFd, 0, SEEK_CUR);
            if (position >= 0 && position <= sourceStat.st_size &&
                static_cast<uint64_t>(sourceStat.st_size - position) > kLimit) {
                return fail("RAW input exceeds scratch safety limit");
            }
        }
        std::vector<uint8_t> chunk(1U << 20);
        scratch_ = ::dup(scratchFd);
        if (scratch_ < 0) return fail("failed to duplicate RAW scratch fd");
        // Owned for the whole copy, so no exit path -- including a bad_alloc from
        // building an error string -- can leak the duplicated provider descriptor.
        const ScopedFd sourceOwner(::dup(sourceFd));
        const int source = sourceOwner.get();
        if (source < 0) return fail("failed to duplicate RAW source fd");
        if (::ftruncate(scratch_, 0) != 0 || ::lseek(scratch_, 0, SEEK_SET) != 0) {
            return fail("failed to reset RAW scratch fd");
        }
        // 1 MiB reads (chunk above), as in fd_read_all.h (#287): on a MediaStore/SAF
        // descriptor (FUSE) each read is a provider round trip, so small chunks dominate.
#if defined(POSIX_FADV_SEQUENTIAL)
        (void)::posix_fadvise(source, 0, 0, POSIX_FADV_SEQUENTIAL);
#endif
        for (;;) {
            if (options.cancelFlag != nullptr &&
                options.cancelFlag->load(std::memory_order_acquire)) {
                return fail("decode cancelled", SFRAW_ERR_CANCELLED);
            }
            const ssize_t count = ::read(source, chunk.data(), chunk.size());
            if (count < 0 && errno == EINTR) continue;
            if (count < 0) {
                return fail("failed to read RAW from fd");
            }
            if (count == 0) break;
            if (static_cast<size_t>(count) > kLimit - length_) {
                return fail("RAW input exceeds scratch safety limit");
            }
            size_t written = 0;
            while (written < static_cast<size_t>(count)) {
                if (options.cancelFlag != nullptr &&
                    options.cancelFlag->load(std::memory_order_acquire)) {
                    return fail("decode cancelled", SFRAW_ERR_CANCELLED);
                }
                const ssize_t n = ::write(scratch_, chunk.data() + written,
                                          static_cast<size_t>(count) - written);
                if (n < 0 && errno == EINTR) continue;
                if (n <= 0) {
                    return fail("failed to write RAW scratch fd");
                }
                written += static_cast<size_t>(n);
            }
            length_ += static_cast<size_t>(count);
        }
        if (options.cancelFlag != nullptr &&
            options.cancelFlag->load(std::memory_order_acquire)) {
            return fail("decode cancelled", SFRAW_ERR_CANCELLED);
        }
        if (length_ == 0) return fail("failed to read RAW from fd");
        if (::lseek(scratch_, 0, SEEK_SET) != 0) {
            return fail("failed to rewind RAW scratch fd");
        }
        mapped_ = ::mmap(nullptr, length_, PROT_READ, MAP_PRIVATE, scratch_, 0);
        if (mapped_ == MAP_FAILED) {
            return fail("failed to map RAW scratch input",
                        errno == ENOMEM ? SFRAW_ERR_NO_MEMORY : SFRAW_ERR_INPUT);
        }
        usable_ = true;
        return true;
    }

 private:
    int scratch_ = -1;
    void* mapped_ = MAP_FAILED;
    void* editingMap_ = MAP_FAILED;
    size_t length_ = 0;
    bool usable_ = false;
    bool editing_ = false;
    bool edited_ = false;
};

}  // namespace argentroom

#endif  // SPECTRAFILM_RAW_INPUT_SNAPSHOT_H
