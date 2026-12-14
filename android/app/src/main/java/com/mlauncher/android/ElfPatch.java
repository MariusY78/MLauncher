package com.mlauncher.android;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Parche de libUE4.so para redirigir curl (13 dic 2026). Genérico para cualquier build arm64 que exporte
 * curl_easy_setopt (Fortnite tiene DT_SYMBOLIC, así que no hay PLT que enganchar):
 *  - busca curl_easy_setopt en .dynsym y comprueba que empiece con stp x20,x19,[sp,#-32]! / stp x29,x30,[sp,#16] /
 *    add x29,sp,#16 (si no, no toca nada);
 *  - la ranura de 8 bytes va al final de .bss (fin del PT_LOAD escribible, alineado a 8, en la misma página);
 *  - escribe ADRP X16, ranura / LDR X16,[X16,#off] / BR X16 sobre esas 3 instrucciones.
 * Devuelve {rva de la ranura, rva de setopt+12} para libmlauncher.so, o null si no se pudo.
 */
final class ElfPatch {
    private ElfPatch() {}

    static final int I0 = 0xa9be4ff4, I1 = 0xa9017bfd, I2 = 0x910043fd;

    static long[] patch(File so) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(so, "rw")) {
            ByteBuffer eh = read(f, 0, 64);
            if (eh.getInt(0) != 0x464c457f || eh.get(4) != 2) throw new IOException("no es ELF64");
            long phoff = eh.getLong(32), shoff = eh.getLong(40);
            int phentsize = eh.getShort(54) & 0xffff, phnum = eh.getShort(56) & 0xffff;
            int shentsize = eh.getShort(58) & 0xffff, shnum = eh.getShort(60) & 0xffff;
            // Fin del segmento escribible (memoria): ahí termina .bss.
            long rwEnd = 0, textOff = 0, textVaddr = 0;
            for (int i = 0; i < phnum; i++) {
                ByteBuffer ph = read(f, phoff + (long) i * phentsize, phentsize);
                if (ph.getInt(0) != 1) continue;                     // PT_LOAD
                int flags = ph.getInt(4);
                long off = ph.getLong(8), vaddr = ph.getLong(16), memsz = ph.getLong(40);
                if ((flags & 2) != 0) rwEnd = Math.max(rwEnd, vaddr + memsz);
                if ((flags & 1) != 0) { textOff = off; textVaddr = vaddr; }
            }
            // .dynsym / .dynstr
            long symOff = 0, symSize = 0, strOff = 0;
            for (int i = 0; i < shnum; i++) {
                ByteBuffer sh = read(f, shoff + (long) i * shentsize, shentsize);
                int type = sh.getInt(4);
                if (type == 11) {                                    // SHT_DYNSYM
                    symOff = sh.getLong(24); symSize = sh.getLong(32);
                    int link = sh.getInt(40);
                    ByteBuffer str = read(f, shoff + (long) link * shentsize, shentsize);
                    strOff = str.getLong(24);
                }
            }
            if (symOff == 0) throw new IOException("sin .dynsym");
            byte[] want = "curl_easy_setopt".getBytes(StandardCharsets.US_ASCII);
            long setopt = 0;
            ByteBuffer syms = read(f, symOff, (int) symSize);
            for (int i = 0; i + 24 <= symSize; i += 24) {
                int name = syms.getInt(i);
                long value = syms.getLong(i + 8);
                if (value == 0) continue;
                byte[] got = new byte[want.length + 1];
                f.seek(strOff + name);
                f.readFully(got);
                boolean eq = got[want.length] == 0;
                for (int k = 0; eq && k < want.length; k++) eq = got[k] == want[k];
                if (eq) { setopt = value; break; }
            }
            if (setopt == 0) throw new IOException("sin curl_easy_setopt");
            long fileAt = setopt - textVaddr + textOff;
            ByteBuffer code = read(f, fileAt, 12);
            int c0 = code.getInt(0), c1 = code.getInt(4), c2 = code.getInt(8);
            long slot = (rwEnd + 7) & ~7L;
            if ((slot & ~0xfffL) != ((slot + 8 - 1) & ~0xfffL)) throw new IOException("la ranura cruza de página");
            int adrp = adrp(16, setopt, slot);
            int ldr = 0xf9400000 | (int) (((slot & 0xfff) / 8) << 10) | (16 << 5) | 16;
            int br = 0xd61f0200;
            if (c0 == adrp && c1 == ldr && c2 == br) return new long[] { slot, setopt + 12 };   // ya estaba parchada
            if (c0 != I0 || c1 != I1 || c2 != I2)
                throw new IOException(String.format("curl_easy_setopt no empieza como se esperaba (%08x %08x %08x)", c0, c1, c2));
            ByteBuffer out = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
            out.putInt(adrp).putInt(ldr).putInt(br);
            f.seek(fileAt);
            f.write(out.array());
            return new long[] { slot, setopt + 12 };
        }
    }

    static int adrp(int rd, long pc, long target) {
        long delta = ((target & ~0xfffL) - (pc & ~0xfffL)) >> 12;
        int immlo = (int) (delta & 3), immhi = (int) ((delta >> 2) & 0x7ffff);
        return 0x90000000 | (immlo << 29) | (immhi << 5) | rd;
    }

    static ByteBuffer read(RandomAccessFile f, long at, int len) throws IOException {
        byte[] b = new byte[len];
        f.seek(at);
        f.readFully(b);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }
}
