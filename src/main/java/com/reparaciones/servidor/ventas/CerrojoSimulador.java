package com.reparaciones.servidor.ventas;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Un solo cerrojo para la lectura del Simulador (fase 2) y el volcador: la lectura (leer la hoja, comparar con lo que quiere el
 *  ERP y aplicar) y una pasada del volcador (leer, escribir y apuntar) nunca se mezclan. Asi la lectura no compara con una foto de
 *  la hoja anterior a una escritura del volcador (lo que abriria un conflicto falso que no se cierra solo). */
@Component
public class CerrojoSimulador {

    private final ReentrantLock cerrojo = new ReentrantLock();

    /** La lectura: espera a que termine la pasada del volcador que este en marcha. */
    public <T> T con(Supplier<T> trabajo) {
        cerrojo.lock();
        try {
            return trabajo.get();
        } finally {
            cerrojo.unlock();
        }
    }

    /** El volcador: si la lectura esta en marcha no espera (lo intenta en la pasada siguiente). false si no se hizo. */
    public boolean siEstaLibre(Runnable trabajo) {
        if (!cerrojo.tryLock()) return false;
        try {
            trabajo.run();
            return true;
        } finally {
            cerrojo.unlock();
        }
    }

    public boolean ocupado() {
        return cerrojo.isLocked();
    }
}
