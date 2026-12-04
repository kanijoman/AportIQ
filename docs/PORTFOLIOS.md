# Carteras, posiciones y ledger

## Modelo de instancia y propiedad

AportIQ funciona inicialmente como **una instancia por propietario**. Una instancia tiene un único propietario y puede contener varias carteras independientes, todas pertenecientes a esa persona. Cada usuario que utilice AportIQ tendrá su propia instancia y sus propios datos y credenciales.

No se implementan en el MVP usuarios adicionales, invitaciones, carteras compartidas ni roles dentro de una instancia. Monousuario no significa desprotegido: el acceso a una instancia remota y sus secretos deben protegerse en función del modo de despliegue.

## Carteras y cuentas de broker

Una cartera representa una unidad lógica de inversión y seguimiento, con nombre, moneda base, estado y política de riesgo. El propietario puede separar, por ejemplo, estrategias, objetivos, horizontes o grupos de activos en carteras diferentes.

Una cuenta de broker es la cuenta externa donde se mantienen efectivo, instrumentos y órdenes. No debe suponerse que una cartera equivale siempre a una cuenta de broker: una cuenta podría alimentar varias carteras virtuales, o una cartera podría consolidar posiciones de más de una cuenta, si el modelo operativo lo requiere. Esta relación deberá definirse antes de implementar la reconciliación.

## Libro de operaciones como fuente de verdad

El ledger será un registro de eventos inmutable o corregible mediante eventos compensatorios. No se sobrescriben operaciones históricas de forma silenciosa. Debe representar:
- aportaciones y retiradas de efectivo;
- compras y ventas, incluyendo fills parciales;
- comisiones, cánones, impuestos y otros costes;
- dividendos, intereses y distribuciones;
- splits, consolidaciones y otras acciones corporativas;
- transferencias entre efectivo e instrumentos;
- ajustes y reconciliaciones documentados.

## Posiciones y coste medio

Las posiciones se reconstruyen a partir de eventos contabilizados. El coste medio debe tener convención explícita por instrumento y cartera, incluyendo comisión de compra, divisa y ajustes por corporate actions. Diferenciar coste histórico, precio de mercado, P&L realizado y no realizado.

No asumir que el coste medio contable equivale a coste fiscal. La fiscalidad se documentará separadamente cuando se determine jurisdicción y método.

## Dinero y divisas

Usar decimales exactos para importes, cantidades y precios; nunca float binario en contabilidad. Cada movimiento conserva moneda original, tipo de cambio, timestamp y fuente. La moneda base de cartera facilita informes, pero no elimina el desglose por divisa.

## Reconciliación

Contrastar posiciones, efectivo, órdenes y fills con fuentes externas (extractos/API). Las discrepancias deben quedar visibles y bloquear nuevas operaciones sensibles hasta resolverlas. Mantener historial de ajustes y su razón.

## Evolución futura

El modelo puede incorporar más de un usuario o titular en el futuro, pero no debe introducir ahora tablas, roles, invitaciones ni políticas de autorización que no sean necesarias para la instancia monousuario. Priorizar la separación correcta entre propietario, cuentas de broker, carteras y eventos financieros.
