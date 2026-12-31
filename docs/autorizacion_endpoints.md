# Autorización de endpoints por rol

## Por qué existe este documento

Desde la 1.4.0 cada usuario tiene **varios roles, que se suman**: **TECNICO** (repara y recibe trabajo), **LOGISTICA** (gestiona: asigna, corrige, compras, proveedores, teléfonos, pedidos) y **ADMIN** (administra; **incluye LOGISTICA**, nunca TECNICO). El antiguo SUPERTECNICO es tener TECNICO + LOGISTICA. Lo que puede hacer alguien es la suma de lo que da cada rol: hay una autoridad `ROLE_<rol>` por cada rol efectivo (`RolesEfectivos`), así que `hasRole`/`hasAnyRole` deciden sobre esa suma. Quién puede hacer qué lo decide el servidor en cada petición; los clientes (JavaFX y web) se limitan a reflejarlo mostrando u ocultando acciones. Este documento explica el mecanismo y el criterio. El detalle de cada endpoint no se repite aquí: está en las anotaciones de los controllers y en los tests que se citan al final.

## Cómo funciona `@PreAuthorize`

`@PreAuthorize` es una anotación de Spring Security que se coloca sobre un método de un controller, o sobre la clase entera. Antes de ejecutar el método, Spring comprueba que el usuario de la petición cumple la condición; si no la cumple, responde `403 Forbidden` sin llegar al DAO ni a la base de datos.

```java
// Gestión (también el ADMIN, que incluye LOGISTICA)
@PreAuthorize("hasRole('LOGISTICA')")
@PutMapping("/{idRep}")
public void editarReparacion(...) { ... }

// Trabajo propio del técnico
@PreAuthorize("hasRole('TECNICO')")
@PostMapping
public void insertar(...) { ... }
```

Una anotación a nivel de clase vale para todos sus métodos. Para que `@PreAuthorize` funcione, la configuración lleva `@EnableMethodSecurity` (en `SecurityConfig`).

## El rol viaja en el JWT

Al iniciar sesión (`POST /api/auth/login`, la única ruta pública) el servidor firma un token que incluye el usuario, sus roles efectivos (`roles`), la versión de sus roles (`vr`), el rol único equivalente de la 1.3.1 (`rol`, solo para poder volver atrás) y, si lo tiene, su técnico (`idTec`). Un token de la 1.3.1, solo con `rol`, se traduce (SUPERTECNICO → TECNICO + LOGISTICA). Si la versión de los roles de la base no coincide con la del token (le han cambiado los roles con la sesión abierta), `401` con «Tus permisos han cambiado; vuelve a entrar.». En cada petición, `JwtAuthFilter` valida el token y construye con esos datos el `UsuarioPrincipal`: de él salen tanto el rol que evalúa `@PreAuthorize` como el técnico que usan las reglas de más abajo. Los controllers lo reciben con `@AuthenticationPrincipal`.

- Petición sin cabecera `Authorization`: `403`.
- Token inválido o caducado: `401`.
- Token válido sin el rol o la propiedad exigidos: `403`, con el motivo en `message` cuando lo decide una regla propia.

## Criterio general

- **Lecturas (GET):** exigen sesión y, donde su controller lo anota, también rol: las de administración (usuarios y logs: ADMIN), las solicitudes de pieza (LOGISTICA), las solicitudes de stock (LOGISTICA), los tipos de pieza que vende un proveedor (`GET /api/proveedores/{idProv}/piezas`, 0.9.9: LOGISTICA) y el detalle de edición de una reparación (LOGISTICA). Los pedidos (`GET /api/compras` y `GET /api/compras-otros`) y los proveedores (`GET /api/proveedores`) los lee LOGISTICA (antes SUPERTECNICO y ADMIN) desde la 0.9.16; entre el 2026-05-18 y la 0.9.15 también los leía TECNICO. «Pedidos como la hoja» (`GET /api/pedidos/filas`, `GET /api/pedidos/filas/{id}/recomendados`, `GET /api/pedidos/filas/{id}/cambios`, `GET /api/pedidos/filas/{id}/etiqueta`, `GET /api/pedidos/fuentes` y `GET /api/pedidos/asociaciones`) lo lee LOGISTICA; el TECNICO recibe `403`. Los tres historiales (`GET /api/reparaciones/historial`, `GET /api/glass/historial`, `GET /api/pulidos/historial`) y lo ya reparado de un IMEI (`GET /api/reparaciones/imei/{imei}/ya-reparados`) los lee LOGISTICA desde la 1.21.0; sin ella, `403` (antes el TECNICO leía los suyos). Las demás consultas de un IMEI siguen abiertas al TECNICO: las usa su formulario. Las listas del taller se acotan además por técnico con `FiltroTecnico`. El día del técnico (`GET /api/mi-progreso`, 1.21.0) lo lee TECNICO con ficha de técnico, y solo el suyo: es el del token y no tiene parámetros; sin el rol o sin ficha, `403`. Los días al 100 % de todos (`GET /api/rendimiento/dias-100`, 1.21.0) los lee RENDIMIENTO, como todo `/api/rendimiento/**` (el ADMIN lo incluye); sin él, `403`. La previsión de pedidos de `GET /api/componentes/gestionados` (consumo/día y cuánto pedir) solo se rellena con LOGISTICA; a un TECNICO le llega nula. `GET /api/componentes/gestionados` trae además `pendiente` (unidades en pedidos pendientes) y `proveedores` (ids de los proveedores que venden alguna pieza de su grupo) solo con LOGISTICA; a un TECNICO le llegan nulos.
- **Escrituras (POST, PUT, PATCH, DELETE):** exigen el rol al que los clientes ofrecen esa acción.
  - **Gestión del taller** — asignar, reasignar, editar o eliminar trabajos, catálogo y stock de componentes, compras, gestión de solicitudes, cambiar el tipo de una asignación abierta (`PATCH /api/reparaciones/asignaciones/{idRep}/tipo`, 1.7.0), tipos de pieza que vende cada proveedor (`PUT /api/proveedores/{idProv}/piezas`, 0.9.9; ): **LOGISTICA** (desde la 1.4.0 también el ADMIN, que la incluye; antes solo SUPERTECNICO).
  - **Administración** — usuarios, logs, valores de dificultad, stock mínimo de los componentes y parámetros de la previsión de pedidos: **ADMIN**.
  - **Pedidos como la hoja** — poner, cambiar o quitar el IMEI de una fila (`PUT /api/pedidos/filas/{id}/imei`) marcar o desmarcar «falta enviar» (`PUT /api/pedidos/filas/{id}/falta-enviar`) poner o quitar la marca de la fila (`PUT /api/pedidos/filas/{id}/marca`) y validar o quitar la validación del SKU del IMEI (`PUT /api/pedidos/filas/{id}/validacion`): **LOGISTICA** (el ADMIN la incluye).
  - **Lista de IMEI vendidos para el bot de stock** (`GET /api/pedidos/vendidos`): no es de ningún rol de usuario. Se entra solo con la clave de máquina de la cabecera `X-API-Key` (`ClaveVendidosFilter`, ajuste `PEDIDOS_VENDIDOS_CLAVE`): ajuste vacío `404`, sin clave o con otra `401`; un token de usuario (ADMIN incluido) no vale y la clave no vale para ninguna otra ruta.
  - **Aviso del plugin de la web** (`POST /api/pedidos/sincronizados`): tampoco es de ningún rol de usuario. Clave de máquina en `X-API-Key` (`ClaveSincronizadosFilter`, ajuste propio `PEDIDOS_SINCRONIZADOS_CLAVE`, distinto del de los vendidos: una clave solo de lectura da `401` aquí): ajuste sin clave válida `404`, sin clave o con otra `401`; un token de usuario no vale y la clave no abre ninguna otra ruta.
  - **Asociaciones de los libros de ventas de Amazon** (`POST /api/pedidos/asociaciones`): no es de ningún rol de usuario. Clave de máquina en `X-API-Key` (`ClaveAsociacionesFilter`, ajuste propio `PEDIDOS_ASOCIACIONES_CLAVE`: las claves de vendidos o del plugin dan `401` aquí): ajuste sin clave válida `404`, sin clave o con otra `401`; un token de usuario no vale y la clave no abre ninguna otra ruta. Solo el `POST` es de la clave: la lista de la última pasada (`GET /api/pedidos/asociaciones`) la lee LOGISTICA con su token (TECNICO `403`; la clave sola, `403`).
  - **Bot de stock de NSYS** (`GET /api/bot/devoluciones`, `POST /api/bot/movimientos`): no es de ningún rol de usuario. Clave de máquina en `X-API-Key` (`ClaveBotFilter`, ajuste propio `PEDIDOS_BOT_CLAVE`: la de vendidos da `401` aquí): ajuste sin clave válida `404`, sin clave o con otra `401`; un token de usuario no vale y la clave no abre ninguna otra ruta.
  - **Carga del histórico de «Pedidos como la hoja»** (`POST` y `GET /api/pedidos/historico`): solo **ADMIN**; quien solo tiene TECNICO y/o LOGISTICA recibe `403`.
  - **Trabajo propio del técnico** — completar, guardar una fila, registrar un componente agotado, borrador del formulario, "por cerrar", entrega y llegada de glass, crear una solicitud de stock: **TECNICO**, siempre sobre sus propias asignaciones. `POST /api/reparaciones/completa` admite también LOGISTICA: sin asignación es una corrección de gestión (ver abajo).
- Un endpoint nuevo se anota en el mismo cambio que lo crea, con un test que compruebe al menos un rol admitido y uno no admitido.

## Regla del `?tecnico=` (`FiltroTecnico`)

`FiltroTecnico.efectivo(principal, tecnico)` decide qué técnico filtra el DAO en las seis listas del taller (`GET /api/reparaciones/historial`, `/api/reparaciones/asignaciones`, `/api/glass/historial`, `/api/glass/asignaciones`, `/api/pulidos/historial`, `/api/pulidos/asignaciones`) y en `GET /api/reparaciones/pendientes/contadores`:

- **TECNICO**: el filtro es siempre su `idTec`. Sin parámetro o con su propio id recibe lo suyo; si pide otro técnico, `403` con el motivo "Solo puedes consultar tus propios trabajos" (sin llegar al DAO). Un TECNICO sin `idTec` también recibe `403`. Quien no tiene LOGISTICA se trata como TECNICO.
- **Con LOGISTICA** (también el ADMIN): filtro libre (sin parámetro, todos; con parámetro, ese técnico).
- **Contadores**: sin `?tecnico=` se cuentan los del técnico del token, también con TECNICO + LOGISTICA; quien no tiene técnico recibe `{0, 0, 0}` sin consultar.
- **Historiales**: desde la 1.21.0 exigen LOGISTICA antes de llegar a esta regla, así que en la práctica el caso del TECNICO solo se da en las tres listas de asignaciones y en los contadores. La regla se queda puesta en los historiales como segunda barrera.

## Regla de las escrituras del formulario (`PropiedadAsignacion`)

`PropiedadAsignacion` vive junto a `FiltroTecnico` y se aplica en `POST /api/reparaciones/completa`, `POST /api/reparaciones/{idAsignacion}/filas`, `POST /api/reparaciones/{idAsignacion}/agotar-componente` y `GET|PUT|DELETE /api/reparaciones/{idRep}/borrador` (la clave del borrador es el id de la asignación):

- **El técnico de cada trabajo es el del token.** `tecnicoEfectivo(principal, idTecDueno)` devuelve siempre el `idTec` del token; el `idTec` que envíe el cliente en el cuerpo no interviene (se acepta, para que los clientes anteriores sigan funcionando, y se ignora).
- **Solo se trabaja sobre asignaciones propias**, y exige el rol TECNICO (1.4.0): si la asignación es de otro técnico, el token no tiene técnico o no tiene TECNICO, `403` con el motivo "Solo puedes trabajar sobre tus propias asignaciones". Si la asignación no existe, la regla deja pasar y el DAO responde su `409` de asignación ya eliminada o completada. El borrador, además, solo admite el rol TECNICO.
- **La edición es de logística.** `PUT /api/reparaciones/{idRep}` y `GET /api/reparaciones/{idRep}/detalle-edicion` exigen LOGISTICA (antes SUPERTECNICO; desde la 1.4.0 también el ADMIN). Al añadir filas o acciones a una reparación ya hecha, los clientes llaman a `completa` sin `idAsignacion` y con el `idTec` del técnico **original**: ese caso pasa por `exigirLogistica` (`403` con el motivo "Solo logística puede corregir una reparación ya hecha" sin LOGISTICA) y conserva el `idTec` del cuerpo, para que el trabajo siga a nombre de quien lo hizo.

## Dónde están los tests

| Qué | Test |
|---|---|
| **1.4.0: nada cambia para los usuarios de la 1.3.1** salvo lo que gana el ADMIN (instantánea `src/test/resources/autorizacion-1.3.1.txt` de todas las `@PreAuthorize`, evaluada antes y después), y ninguna comprobación nombra a SUPERTECNICO | `security/EquivalenciaAutorizacionTest` |
| Roles efectivos (ADMIN ⊇ LOGISTICA), traducción del rol de la 1.3.1, token, versión de los roles | `security/RolesEfectivosTest`, `security/JwtAuthFilterEstadoTest`, `security/EstadoUsuarioServiceTest` |
| Gestión › Usuarios (solo ADMIN; reglas: Técnico con trabajo pendiente, administradores fuera de la aplicación) | `administracion/RolesUsuariosTest`, `administracion/UsuariosControllerTest`, `administracion/ReglasRolesTest` |
| Regla del `?tecnico=` | `security/FiltroTecnicoTest`, `controller/FiltroTecnicoControllersTest`, `controller/ReparacionControllerContadoresTest` |
| Roles de los tres historiales y de lo ya reparado de un IMEI (LOGISTICA; 403 a TECNICO y RENDIMIENTO), y consultas del IMEI abiertas al TECNICO | `controller/RolesRutasDeUnRolTest` |
| Roles de `GET /api/mi-progreso` (TECNICO con ficha; solo lo propio) y de `GET /api/rendimiento/dias-100` (RENDIMIENTO) | `rendimiento/MiProgresoControllerTest`, `rendimiento/Dias100ControllerTest` |
| Regla de propiedad de la asignación | `security/PropiedadAsignacionTest`, `controller/PropiedadAsignacionControllersTest` |
| Roles de la edición y del borrador (cadena de seguridad real, MockMvc) | `controller/RolesReparacionFormularioTest` |
| Roles de solicitudes de stock (MockMvc) | `controller/RolesSolicitudesStockTest` |
| Roles de los bloques de pedidos (cadena de seguridad real, MockMvc) | `controller/RolesBloquesCompraTest` |
| Roles de «Pedidos como la hoja» (las cuatro rutas, cadena de seguridad real, MockMvc) | `controller/RolesPedidosTest` |
| Roles de la carga del histórico (solo ADMIN; 403 sin ADMIN) | `controller/RolesHistoricoPedidosTest` |
| Clave de máquina de los vendidos para el bot (200, 401, 400, token de usuario y clave en otras rutas) | `controller/RolesVendidosTest` |
| Esa ruta apagada (ajuste vacío: 404 para todos) | `controller/RolesVendidosApagadaTest` |
| Clave de escritura del aviso del plugin (200, 401 con la clave solo de vendidos, token de usuario, otras rutas) | `controller/RolesSincronizadosTest` |
| Esa ruta apagada (sin ajuste: 404 para todos) | `controller/RolesSincronizadosApagadaTest` |
| Clave de máquina del bot de stock (200, 401, 400, token, otras rutas) | `controller/RolesBotTest` |
| Esa ruta apagada (404) | `controller/RolesBotApagadaTest` |
| Roles del GET y el PUT de las piezas de un proveedor (cadena de seguridad real, MockMvc) | `controller/RolesPiezasProveedorTest` |
| Mínimo y parámetros solo ADMIN | `controller/RolesParametrosPrevisionTest`, `controller/ParametroControllerTest` |
| Dueño de la asignación en la entrega y la llegada de glass | `controller/ReparacionControllerEntregaGlassTest` |
| Sin sesión (`403`) y token inválido (`401`) | `OpenApiContractTest.elContextoArrancaYElContratoExigeSesion` |

Los tests de controller que llaman al método Java directamente (con DAOs de Mockito) comprueban las reglas propias, pero no ejercitan `@PreAuthorize`; los roles se comprueban con MockMvc y un token generado con `JwtUtil`, sin base de datos.
