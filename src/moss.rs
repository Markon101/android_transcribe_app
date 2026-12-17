//! Late-bound plugins keep upstream-only builds usable. Each plugin owns
//! its entire C++ ABI and a process-lifetime ggml backend.
use libloading::Library;
use std::ffi::{c_char, c_void, CStr, CString};
use std::io::Read;
use std::os::unix::ffi::OsStrExt;
use std::path::Path;
use std::sync::{Mutex, OnceLock};

// Both pinned GGUF v3 conversions put general.architecture first. Check the
// typed field, never the display name or a substring in the vocabulary.
fn matches(header: &[u8]) -> bool {
    header.starts_with(b"GGUF\x03\0\0\0")
        && header.get(24..).is_some_and(|kv| kv.starts_with(
            b"\x14\0\0\0\0\0\0\0general.architecture\x08\0\0\0\x17\0\0\0\0\0\0\0moss_transcribe_diarize"
        ))
}

pub fn recognizes(path: &Path) -> Result<bool, String> {
    let mut header = [0; 87];
    std::fs::File::open(path)
        .and_then(|mut f| f.read_exact(&mut header))
        .map_err(|e| format!("cannot read model header: {e}"))?;
    Ok(matches(&header))
}

type Open = unsafe extern "C" fn(*const c_char, i32) -> *mut c_void;
type Run = unsafe extern "C" fn(*mut c_void, *const f32, i32, f64, *mut u64) -> *const c_char;
type Close = unsafe extern "C" fn(*mut c_void);

struct Api {
    _library: Library,
    open: Open,
    run: Run,
    close: Close,
}

impl Api {
    fn load(name: &str) -> Result<Self, libloading::Error> {
        // SAFETY: fixed names in our app namespace, signatures from native/bridge.cpp.
        // The owning Library stays in a static for the lifetime of its function pointers.
        unsafe {
            let library = Library::new(name)?;
            Ok(Self {
                open: *library.get(b"astra_open")?,
                run: *library.get(b"astra_run_v2")?,
                close: *library.get(b"astra_close")?,
                _library: library,
            })
        }
    }
}

static CPU: OnceLock<Result<Api, libloading::Error>> = OnceLock::new();
static HTP: OnceLock<Result<Api, libloading::Error>> = OnceLock::new();
static LOCK: Mutex<()> = Mutex::new(());

pub struct Session {
    api: &'static Api,
    handle: *mut c_void,
    htp: bool,
    path: CString,
    threads: i32,
    pub counts: [u64; 3],
}

// SAFETY: opaque contexts may move between threads. The lock also covers
// concurrent engine generations during reload, including destructors.
unsafe impl Send for Session {}

impl Session {
    pub fn load(path: &Path, threads: i32, cpu_only: bool) -> Result<Self, String> {
        let path = CString::new(path.as_os_str().as_bytes()).map_err(|e| e.to_string())?;
        let _guard = LOCK.lock().unwrap_or_else(|p| p.into_inner());
        if !cpu_only && std::env::var_os("ASTRA_DSP_READY").is_some() {
            match Self::open(path.clone(), threads, true) {
                Ok(s) => return Ok(s),
                Err(e) => log::warn!("HTP unavailable, retrying on CPU: {e}"),
            }
        }
        Self::open(path, threads, false)
    }

    fn open(path: CString, threads: i32, htp: bool) -> Result<Self, String> {
        let api = if htp {
            HTP.get_or_init(|| Api::load("libastra_htp.so"))
        } else {
            CPU.get_or_init(|| Api::load("libastra_cpu.so"))
        }
        .as_ref()
        .map_err(|e| format!("MOSS plugin unavailable: {e}"))?;
        let handle = unsafe { (api.open)(path.as_ptr(), threads) };
        if handle.is_null() {
            return Err("MOSS load failed. Check model compatibility and free memory.".into());
        }
        Ok(Self {
            api,
            handle,
            htp,
            path,
            threads,
            counts: [0; 3],
        })
    }

    pub fn status(&self) -> &'static str {
        if self.htp {
            "Ready (MOSS HTP, transcription only)"
        } else {
            "Ready (MOSS CPU, transcription only)"
        }
    }

    pub fn run(&mut self, samples: &[f32], offset: f64) -> Result<String, String> {
        let guard = LOCK.lock().unwrap_or_else(|p| p.into_inner());
        let execute = |s: &mut Session| unsafe {
            (s.api.run)(
                s.handle,
                samples.as_ptr(),
                samples.len() as i32,
                offset,
                s.counts.as_mut_ptr(),
            )
        };
        let mut text = execute(self);
        if text.is_null() && self.htp {
            log::warn!("MOSS HTP run failed, switching to CPU");
            unsafe { (self.api.close)(self.handle) };
            self.handle = std::ptr::null_mut();
            let mut cpu = Self::open(self.path.clone(), self.threads, false)?;
            std::mem::swap(self, &mut cpu);
            text = execute(self);
            // The old handle has already been closed. Drop ignores null.
        }
        if text.is_null() {
            return Err("MOSS could not decode speech segments".into());
        }
        // The borrowed string is stable until the next run or close.
        let output = unsafe { CStr::from_ptr(text) }
            .to_string_lossy()
            .into_owned();
        drop(guard);
        Ok(output)
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        if !self.handle.is_null() {
            let _guard = LOCK.lock().unwrap_or_else(|p| p.into_inner());
            unsafe { (self.api.close)(self.handle) };
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn typed_architecture_only() {
        let mut h = vec![0; 24];
        h[..5].copy_from_slice(b"GGUF\x03");
        h.extend(20u64.to_le_bytes());
        h.extend(b"general.architecture");
        h.extend(8u32.to_le_bytes());
        h.extend(23u64.to_le_bytes());
        h.extend(b"moss_transcribe_diarize");
        assert!(super::matches(&h));
        assert!(!super::matches(&h[..86]));
        h[52] = 4;
        assert!(!super::matches(&h));
    }
}
