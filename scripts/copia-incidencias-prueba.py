#!/usr/bin/env python3
"""Escribe una copia SQLite INVENTADA con la forma de la copia de incidencias que lee el espejo (tablas inc, hist, listas, meta).

Uso: python scripts/copia-incidencias-prueba.py <salida.db>

Solo para probar la importación nocturna en preprod sin datos reales. Fechas relativas a hoy, para que salgan avisos.
Solo biblioteca estándar.
"""
import json
import os
import sqlite3
import sys
from datetime import datetime, timedelta

MOTIVOS = ["bat", "lcd", "cam", "sonido", "reinicia", "botones", "red", "FACE", "estetico", "placa", "rotura", "pieza",
           "ESIM", "Bloqueado", "software", "cliente", "sinmotivo", "error", "Extravio", "otro", "no_enciende", "carga"]

AHORA = datetime.now().replace(second=0, microsecond=0)


def hace(dias, horas=0):
    return AHORA - timedelta(days=dias, hours=horas)


def hm(d):
    return d.strftime("%Y-%m-%dT%H:%M")


def hms(d):
    return d.strftime("%Y-%m-%dT%H:%M:%S")


def ymd(d):
    return d.strftime("%Y-%m-%d")


def imei(n):
    return "35000000009%04d" % n


def base(n, cliente, estado, desde, **extra):
    d = {
        "numero": "R%d" % (9000 + n),
        "creada": hm(desde - timedelta(days=2)),
        "cliente": "Cliente Prueba " + cliente,
        "pedido": "PED-PRUEBA-%03d" % n,
        "compra": ymd(desde - timedelta(days=60)),
        "sku": "SKU-PRUEBA-%d" % n,
        "modelo": "Modelo Prueba %d" % n,
        "imei": imei(n),
        "motivo_cat": ["bat"],
        "motivo": "Motivo inventado %d" % n,
        "estado": estado,
        "estado_desde": hm(desde),
        "como_llega": "recogida",
        "telefono": "600000%03d" % n,
        "email": "cliente%d@ejemplo.invalid" % n,
        "direccion": "Calle Inventada %d, 00000 Ciudad Prueba" % n,
        "version": 1,
    }
    d.update(extra)
    return d


def incidencias():
    r = []
    r.append(base(1, "A", "abierta", hace(9), motivo_cat=["lcd", "cam"], aviso="Aviso inventado",
                  recogida_num="REC-0001", como_llega="recogida"))
    r.append(base(2, "B", "llegada", hace(4), caja="CAJA-PRUEBA-1", llegada=hm(hace(4)), llegada_quien="Persona Prueba",
                  llega_con=["Caja original", "Complementos"], seguimiento="SEG-0002",
                  notas=[{"t": hms(hace(4)), "quien": "Persona Prueba", "texto": "Llega con la pantalla rota."}]))
    r.append(base(3, "C", "reparacion", hace(5), caja="CAJA-PRUEBA-2", reparador="Técnico Sin Emparejar",
                  tecnicos=["Técnico Sin Emparejar"], diagnostico_cat=["placa"], diagnostico="Diagnóstico inventado",
                  llegada=hm(hace(6)), llegada_quien="Web", fecha_aprox=True,
                  notas=[{"t": hms(hace(3)), "quien": "Persona Prueba", "texto": "En el banco de trabajo."},
                         {"t": hms(hace(2)), "quien": "Excel", "texto": "Nota automática inventada."}]))
    r.append(base(4, "A", "pieza", hace(3), caja="CAJA-PRUEBA-2", motivo_cat=["rotura"], diagnostico_cat=["lcd"],
                  fotos=["foto-4-a.jpg", "foto-4-b.jpg"], fotos_pendientes=["foto-4-c.jpg"],
                  web={"caso_id": 7001, "envio": "ENV-PRUEBA-4", "cliente_id": 8001, "email": "web4@ejemplo.invalid",
                       "telefono": "611000004", "recogida": "REC-WEB-4", "seguimiento": "SEG-WEB-4"}))
    r.append(base(5, "B", "cliente", hace(6), solucion="reparado", presupuesto=45.5, acepta=None,
                  excel={"k": "K-0005", "tecnicos": ["Técnico Prueba Excel"], "check_imei": "OK",
                         "fecha_recepcion": ymd(hace(8))}))
    r.append(base(6, "C", "devolver", hace(1), atascada=True, solucion="sin_fallo", solucion_motivo="No se reproduce el fallo",
                  reparador="Técnico Sin Emparejar", tecnicos=["Técnico Sin Emparejar"]))
    r.append(base(7, "A", "enviada", hace(2), solucion="reparado", presupuesto="30,00", acepta=True,
                  vuelta={"transportista": "Transportista Prueba", "seguimiento": "SEG-V-0007", "fecha": ymd(hace(2)),
                          "junto": "Cargador"}))
    r.append(base(8, "B", "cerrada", hace(10), solucion="abono", cierre_motivo="Abono inventado", doc_tipo="Factura",
                  doc_num="F-PRUEBA-0008", fotos=["foto-8.jpg"]))
    r.append(base(9, "C", "cerrada", hace(12), solucion="reemplazado", imei_nuevo=imei(10), solucion_motivo="Reemplazo inventado"))
    r.append(base(10, "C", "cerrada", hace(20), archivo=True, solucion="stock"))
    return r


def historial():
    h = []
    for n, (t, quien, campo, antes, despues) in enumerate([
            (hace(2), "Persona Prueba", "estado", "abierta", "llegada"),
            (hace(3), "Persona Prueba", "reparador", None, "Técnico Sin Emparejar"),
            (hace(3), "Web", "caja", None, "CAJA-PRUEBA-2"),
            (hace(1), "Excel", "presupuesto", None, 45.5),
            (hace(5), "Persona Prueba", "tecnicos", [], ["Técnico Sin Emparejar"]),
    ]):
        h.append((3 + (n % 3), hms(t), quien, campo,
                  None if antes is None else json.dumps(antes, ensure_ascii=False),
                  None if despues is None else json.dumps(despues, ensure_ascii=False)))
    h.append((2, hms(hace(4)), "Persona Prueba", "estado", json.dumps("abierta"), json.dumps("llegada")))
    return h


def main():
    if len(sys.argv) != 2:
        sys.exit("Uso: python scripts/copia-incidencias-prueba.py <salida.db>")
    salida = sys.argv[1]
    if os.path.exists(salida):
        os.remove(salida)
    carpeta = os.path.dirname(os.path.abspath(salida))
    os.makedirs(carpeta, exist_ok=True)
    c = sqlite3.connect(salida)
    try:
        c.execute("CREATE TABLE inc (id INTEGER PRIMARY KEY, numero TEXT NOT NULL UNIQUE, imei TEXT NOT NULL DEFAULT '',"
                  " imei_nuevo TEXT NOT NULL DEFAULT '', estado TEXT NOT NULL DEFAULT '', datos TEXT NOT NULL)")
        c.execute("CREATE TABLE hist (id INTEGER PRIMARY KEY, inc_id INTEGER NOT NULL, t TEXT, quien TEXT, campo TEXT, antes TEXT, despues TEXT)")
        c.execute("CREATE TABLE listas (nombre TEXT PRIMARY KEY, valores TEXT)")
        c.execute("CREATE TABLE meta (clave TEXT PRIMARY KEY, valor TEXT)")
        for i, d in enumerate(incidencias(), start=1):
            c.execute("INSERT INTO inc (id, numero, imei, imei_nuevo, estado, datos) VALUES (?, ?, ?, ?, ?, ?)",
                      (i, d["numero"], d["imei"], d.get("imei_nuevo", ""), d["estado"], json.dumps(d, ensure_ascii=False)))
        c.executemany("INSERT INTO hist (inc_id, t, quien, campo, antes, despues) VALUES (?, ?, ?, ?, ?, ?)", historial())
        c.execute("INSERT INTO listas VALUES ('motivos', ?)", (json.dumps(MOTIVOS),))
        c.execute("INSERT INTO meta VALUES ('modo_prueba', '0')")
        c.commit()
    finally:
        c.close()
    print("Copia inventada escrita en", salida)


if __name__ == "__main__":
    main()
