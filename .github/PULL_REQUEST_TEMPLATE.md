Épica #

## Qué cambia
<!-- Un punto por issue, con `Closes #N` (o `Refs #N` si es parcial). -->

## Fuera del bloque
<!-- Lo que se deja fuera y su issue. -->

## Comprobado
<!-- Tests nuevos y afectados, prueba de rojo (run o `scripts/red_proof.py`), comprobaciones financieras independientes. -->

## Checklist
- [ ] Test escrito primero (rojo→verde) / test de regresión si es un bug
- [ ] Tests afectados en verde y `python scripts/pre_pr.py` sin bloqueos
- [ ] Importes y fechas contrastados con un cálculo independiente (BigDecimal, divisa, zona)
- [ ] Sin credenciales ni datos financieros personales en código, fixtures ni logs
- [ ] Paper/real aislados y controles de riesgo y aprobación intactos
- [ ] Docs revisados/actualizados (CLAUDE.md / docs/*)
