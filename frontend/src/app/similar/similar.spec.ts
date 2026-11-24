import { becauseText, sourceText, tagsText } from './similar';

describe('becauseText', () => {
  it('explica con los dos juegos que manda el servidor', () => {
    expect(becauseText(['Hades', 'Dead Cells'])).toBe('Porque se parece a Hades y Dead Cells');
  });

  it('con uno solo, sin «y»', () => {
    expect(becauseText(['Hades'])).toBe('Porque se parece a Hades');
  });

  it('sin juegos parecidos no dice nada', () => {
    expect(becauseText([])).toBe('');
  });
});

describe('sourceText', () => {
  it('dice de dónde sale cada recomendación', () => {
    expect(sourceText('vecinos')).toBe('Perfiles parecidos');
    expect(sourceText('contenido')).toBe('Por lo que juegas');
  });
});

describe('tagsText', () => {
  it('enumera las etiquetas que encajan', () => {
    expect(tagsText(['Cozy', 'Relaxing', 'Pixel Graphics'])).toBe('Encaja con: Cozy, Relaxing y Pixel Graphics');
    expect(tagsText(['Cozy'])).toBe('Encaja con: Cozy');
  });

  it('sin etiquetas no dice nada', () => {
    expect(tagsText([])).toBe('');
  });
});
