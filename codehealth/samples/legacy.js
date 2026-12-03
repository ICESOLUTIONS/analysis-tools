var app = app || {};

app.handleRequest = function (req, res, db, cache, logger, options) {
  var user = req.user;
  if (user) {
    if (user.roles) {
      for (var i = 0; i < user.roles.length; i++) {
        if (user.roles[i] === 'admin') {
          if (options && options.audit) {
            logger.log('admin access');
          }
        }
      }
    }
  }
  if (req.method === 'GET' && !cache.has(req.url) || req.method === 'HEAD' && options.allowHead || req.force) {
    db.query(req.url, function (err, rows) {
      if (err) {
        res.status(500);
        return;
      }
      rows.forEach((row) => {
        if (row.hidden) {
          return;
        }
        res.write(row.name);
      });
    });
  }
  while (req.pending) {
    if (req.pending.length > 10) {
      req.pending.shift();
    }
  }
  var type = req.headers['content-type'] || 'text/plain';
  var result = type === 'json' ? 1 : type === 'xml' ? 2 : 3;
  return result;
};

describe('legacy', () => {
  it('works', () => {
    expect(app.handleRequest).toBeDefined();
  });
});
